import { useCallback, useEffect, useState } from 'react';

import { getStatus } from './api/client.ts';
import { BackendCheck } from './components/BackendCheck.tsx';
import { PipelineGraph } from './components/pipeline/PipelineGraph.tsx';
import { ProcessingActions } from './components/ProcessingActions.tsx';
import { UploadPanel } from './components/UploadPanel.tsx';
import type { StatusResponse } from './types/api.ts';

type StatusRead =
  | { readonly kind: 'none' }
  | { readonly kind: 'loaded'; readonly status: StatusResponse }
  | { readonly kind: 'unavailable' };

/**
 * Application composition: backend check, upload, and processing of the dataset just uploaded.
 * Status is always read from the server; nothing here predicts it.
 */
export function App() {
  const [datasetId, setDatasetId] = useState<string | null>(null);
  const [read, setRead] = useState<StatusRead>({ kind: 'none' });
  const [reads, setReads] = useState(0);

  const refresh = useCallback(() => {
    setReads((n) => n + 1);
  }, []);

  useEffect(() => {
    if (datasetId === null) {
      return;
    }
    const controller = new AbortController();
    getStatus(datasetId, controller.signal)
      .then((status) => {
        setRead({ kind: 'loaded', status });
      })
      .catch(() => {
        if (!controller.signal.aborted) {
          setRead({ kind: 'unavailable' });
        }
      });
    return () => {
      controller.abort();
    };
  }, [datasetId, reads]);

  return (
    <main>
      <h1>DataOrbit</h1>
      <BackendCheck />
      <UploadPanel
        onDataset={(id) => {
          setDatasetId(id);
          setRead({ kind: 'none' });
        }}
        onStaged={refresh}
      />
      {datasetId !== null && (
        <section aria-labelledby="processing-heading" className="panel">
          <h2 id="processing-heading">Processing</h2>
          <ProcessingActions
            key={datasetId}
            datasetId={datasetId}
            status={read.kind === 'loaded' ? read.status : null}
            onSettled={refresh}
          />
          <PipelineGraph status={read.kind === 'loaded' ? read.status : null} />
          {read.kind === 'loaded' && (
            <p role="status">
              Current step: <strong>{read.status.currentStep}</strong>
              {read.status.lastError !== null && <> ({read.status.lastError})</>}
            </p>
          )}
          {read.kind === 'unavailable' && (
            <p role="alert">
              Could not read the status from the server. This says nothing about the processing itself.{' '}
              <button type="button" onClick={refresh}>
                Refresh status
              </button>
            </p>
          )}
        </section>
      )}
    </main>
  );
}
