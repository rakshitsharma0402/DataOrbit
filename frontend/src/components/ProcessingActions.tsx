import { useEffect, useRef, useState } from 'react';

import { ApiError, executeDataset, isNetworkFailure, retryDataset } from '../api/client.ts';
import type { ExecuteResponse, StatusResponse } from '../types/api.ts';

type Outcome =
  | { readonly kind: 'none' }
  | { readonly kind: 'running'; readonly action: Action }
  | { readonly kind: 'answered'; readonly result: ExecuteResponse }
  | { readonly kind: 'refused'; readonly message: string }
  | { readonly kind: 'lost' };

type Action = 'execute' | 'retry';

interface ProcessingActionsProps {
  readonly datasetId: string;
  /** The last status read, or null before the first read. Decides which actions are offered. */
  readonly status: StatusResponse | null;
  /** Called when processing starts, so the page can watch Status meanwhile. */
  readonly onStarted?: () => void;
  /** Called when the request ends in any way, so the page reads Status again. */
  readonly onSettled: () => void;
  /** For tests: the calls to make. */
  readonly execute?: (datasetId: string) => Promise<ExecuteResponse>;
  readonly retry?: (datasetId: string) => Promise<ExecuteResponse>;
}

/**
 * Execute and controlled retry (handbook chapters 11, 15 and 16).
 *
 * Processing runs on the server; this shows no percentage for it. Whatever happens to the
 * request, the page then reads Status: a lost response is uncertainty, not failure, and a 409 means
 * the server's state has moved on. Nothing is retried automatically. Render it with
 * `key={datasetId}`, so another dataset starts with a fresh outcome.
 */
export function ProcessingActions({
  datasetId,
  status,
  onStarted,
  onSettled,
  execute = executeDataset,
  retry = retryDataset,
}: ProcessingActionsProps) {
  const [outcome, setOutcome] = useState<Outcome>({ kind: 'none' });
  const mounted = useRef(true);

  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);

  const running = outcome.kind === 'running';
  const canExecute = status !== null && status.uploadState === 'STAGED' && status.jobState === null;
  const canRetry = status !== null && status.jobState === 'FAILED' && status.disposition === 'NONE';

  async function run(action: Action) {
    setOutcome({ kind: 'running', action });
    onStarted?.();
    let next: Outcome;
    try {
      next = { kind: 'answered', result: await (action === 'execute' ? execute : retry)(datasetId) };
    } catch (error: unknown) {
      if (error instanceof ApiError) {
        next = { kind: 'refused', message: error.message };
      } else if (isNetworkFailure(error)) {
        next = { kind: 'lost' };
      } else {
        next = { kind: 'refused', message: 'The request failed unexpectedly.' };
      }
    }
    if (mounted.current) {
      setOutcome(next);
      onSettled();
    }
  }

  if (!canExecute && !canRetry && outcome.kind === 'none') {
    return null;
  }

  return (
    <div className="processing-actions">
      <div className="actions">
        {canExecute && (
          <button type="button" disabled={running} onClick={() => void run('execute')}>
            Process file
          </button>
        )}
        {canRetry && (
          <button type="button" disabled={running} onClick={() => void run('retry')}>
            Retry processing
          </button>
        )}
      </div>
      <OutcomeText outcome={outcome} />
    </div>
  );
}

function OutcomeText({ outcome }: { readonly outcome: Outcome }) {
  switch (outcome.kind) {
    case 'none':
      return null;
    case 'running':
      return (
        <p role="status">
          {outcome.action === 'execute' ? 'Processing' : 'Retrying'} on the server. The steps below come from the
          server's recorded status.
        </p>
      );
    case 'answered':
      return (
        <p role="status">
          The job finished: <strong>{outcome.result.state}</strong>.
        </p>
      );
    case 'refused':
      return (
        <p role="alert">
          {outcome.message} The status below shows what the server recorded.
        </p>
      );
    case 'lost':
      return (
        <p role="alert">
          The response was lost, so the result is unknown here. Checking the server's status instead; it is shown below.
        </p>
      );
  }
}
