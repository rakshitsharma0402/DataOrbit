import { useState } from 'react';

import { downloadUrl } from '../api/client.ts';
import { useDatasetStatus } from '../hooks/useDatasetStatus.ts';
import { DatasetHistory } from './DatasetHistory.tsx';
import { PipelineGraph } from './pipeline/PipelineGraph.tsx';
import { ProcessingActions } from './ProcessingActions.tsx';

interface DatasetPanelProps {
  readonly datasetId: string;
  /** Called when the server's state for this dataset may have changed. */
  readonly onChanged?: () => void;
}

/**
 * One dataset: its recorded status, the pipeline diagram, processing actions, download and
 * history. Render with `key={datasetId}`. Everything shown comes from the server.
 */
export function DatasetPanel({ datasetId, onChanged }: DatasetPanelProps) {
  const [watching, setWatching] = useState(false);
  const { status, unavailable, polling, refresh } = useDatasetStatus(datasetId, watching);
  const historyVersion = status === null ? 'none' : `${status.jobId ?? ''}|${status.jobState ?? ''}|${status.disposition}`;

  return (
    <section aria-labelledby="dataset-heading" className="panel">
      <h2 id="dataset-heading">Dataset</h2>
      <p>
        <code>{datasetId}</code>
      </p>
      {status === null && !unavailable && <p role="status">Reading the status…</p>}
      {status !== null && (
        <div role="status" aria-live="polite">
          <p>
            Current step: <strong>{status.currentStep}</strong>
            {polling && ' (watching for changes)'}
          </p>
          {status.lastError !== null && <p className="error-text">{status.lastError}</p>}
          {status.cleanupPending && <p>The staged copy will be removed by background maintenance.</p>}
        </div>
      )}
      {unavailable && (
        <p role="alert">
          Could not read the status from the server. This is a problem reading it, not a processing failure.{' '}
          <button type="button" onClick={refresh}>
            Refresh status
          </button>
        </p>
      )}
      <PipelineGraph status={status} />
      <div className="actions">
        <ProcessingActions
          datasetId={datasetId}
          status={status}
          onStarted={() => {
            setWatching(true);
          }}
          onSettled={() => {
            setWatching(false);
            refresh();
            onChanged?.();
          }}
        />
        {status?.disposition === 'STORED' && (
          <a className="button" href={downloadUrl(datasetId)} download>
            Download CSV
          </a>
        )}
        {!polling && (
          <button type="button" onClick={refresh}>
            Refresh status
          </button>
        )}
      </div>
      <DatasetHistory datasetId={datasetId} version={historyVersion} />
    </section>
  );
}
