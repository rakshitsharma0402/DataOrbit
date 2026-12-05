import { useCallback, useEffect, useState } from 'react';

import { getStatus } from '../api/client.ts';
import { ACTIVE_JOB_STATES, type StatusResponse } from '../types/api.ts';

/** How often Status is read while processing is active (handbook chapter 16: every 1 to 2 s). */
export const POLL_INTERVAL_MS = 1_500;

export interface DatasetStatusRead {
  /** The last status the server answered for this dataset, or null before the first answer. */
  readonly status: StatusResponse | null;
  /**
   * Whether the last read failed. This is an observation problem only: it says nothing about the
   * processing itself, and it never replaces the last status the server did answer.
   */
  readonly unavailable: boolean;
  /** Whether another read is scheduled. */
  readonly polling: boolean;
  /** Reads Status once more now, and polls again if processing is active. */
  readonly refresh: () => void;
}

interface Snapshot {
  readonly datasetId: string;
  readonly status: StatusResponse | null;
  readonly unavailable: boolean;
  readonly polling: boolean;
}

/** Whether the server reports work in progress, so Status will change without any user action. */
export function isProcessingActive(status: StatusResponse | null): boolean {
  if (status === null) {
    return false;
  }
  return status.uploadState === 'UPLOADING' || (status.jobState !== null && ACTIVE_JOB_STATES.includes(status.jobState));
}

/**
 * Polls a dataset's Status (handbook chapter 16). Polling is observation, not control:
 *
 * - one request at a time: the next read is scheduled only after the previous one has finished;
 * - every {@link POLL_INTERVAL_MS} while processing is active, or while `watching` (an Execute or
 *   retry request is in flight, so the server is about to change state);
 * - it stops once the server reports a state that will not change by itself, until `refresh`;
 * - on unmount or when the dataset changes, the pending timer is cleared and the request in
 *   flight is aborted, so no state is set afterwards;
 * - a change of `version` reads again, for changes the page itself caused (an upload finishing).
 */
export function useDatasetStatus(datasetId: string, watching = false, version = ''): DatasetStatusRead {
  const [snapshot, setSnapshot] = useState<Snapshot>({ datasetId, status: null, unavailable: false, polling: true });
  const [reads, setReads] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    let timer: ReturnType<typeof setTimeout> | undefined;
    let last: StatusResponse | null = null;

    const read = () => {
      void getStatus(datasetId, controller.signal)
        .then((status) => {
          last = status;
          return false;
        })
        .catch(() => true)
        .then((failed) => {
          if (controller.signal.aborted) {
            return;
          }
          const again = watching || isProcessingActive(last);
          setSnapshot((previous) => ({
            datasetId,
            status: failed ? (previous.datasetId === datasetId ? previous.status : null) : last,
            unavailable: failed,
            polling: again,
          }));
          if (again) {
            timer = setTimeout(read, POLL_INTERVAL_MS);
          }
        });
    };
    read();

    return () => {
      controller.abort();
      if (timer !== undefined) {
        clearTimeout(timer);
      }
    };
  }, [datasetId, watching, reads, version]);

  const refresh = useCallback(() => {
    setReads((n) => n + 1);
  }, []);

  if (snapshot.datasetId !== datasetId) {
    return { status: null, unavailable: false, polling: true, refresh };
  }
  return { status: snapshot.status, unavailable: snapshot.unavailable, polling: snapshot.polling, refresh };
}
