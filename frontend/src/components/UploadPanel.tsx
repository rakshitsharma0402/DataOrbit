import { useEffect, useRef, useState, type SyntheticEvent } from 'react';

import { ApiError, initializeUpload } from '../api/client.ts';
import {
  UploadCancelledError,
  UploadNetworkError,
  uploadContent,
  type TransferProgress,
  type UploadHandle,
} from '../api/upload.ts';
import type { UploadResponse } from '../types/api.ts';
import { formatBytes, percent } from './format.ts';

type Phase =
  | { readonly kind: 'idle' }
  | { readonly kind: 'initializing' }
  | { readonly kind: 'transferring'; readonly datasetId: string; readonly progress: TransferProgress | null }
  | { readonly kind: 'staged'; readonly upload: UploadResponse }
  | { readonly kind: 'failed'; readonly message: string; readonly datasetId: string | null };

interface UploadPanelProps {
  /** Called once a dataset exists, so the rest of the page can follow it. */
  readonly onDataset: (datasetId: string) => void;
  /** Called after the bytes are durably staged. */
  readonly onStaged?: (upload: UploadResponse) => void;
  /** For tests: how upload requests are made. */
  readonly createRequest?: () => XMLHttpRequest;
}

/**
 * Upload Panel (handbook chapter 16): choose a CSV, initialize a dataset, then stream its bytes.
 *
 * The only percentage shown is the browser's own count of bytes sent. "Staged" is shown only after
 * the server has answered that the bytes and their SHA-256 are durably recorded.
 */
export function UploadPanel({ onDataset, onStaged, createRequest }: UploadPanelProps) {
  const [file, setFile] = useState<File | null>(null);
  const [phase, setPhase] = useState<Phase>({ kind: 'idle' });
  const handle = useRef<UploadHandle | null>(null);

  useEffect(
    () => () => {
      handle.current?.cancel();
    },
    [],
  );

  const busy = phase.kind === 'initializing' || phase.kind === 'transferring';

  async function upload(event: SyntheticEvent) {
    event.preventDefault();
    if (file === null || busy) {
      return;
    }
    setPhase({ kind: 'initializing' });
    let datasetId: string | null = null;
    try {
      datasetId = (await initializeUpload(file.name, file.size)).datasetId;
      onDataset(datasetId);
      setPhase({ kind: 'transferring', datasetId, progress: null });
      const id = datasetId;
      handle.current = uploadContent(
        id,
        file,
        (progress) => {
          setPhase({ kind: 'transferring', datasetId: id, progress });
        },
        createRequest,
      );
      const staged = await handle.current.result;
      setPhase({ kind: 'staged', upload: staged });
      onStaged?.(staged);
    } catch (error: unknown) {
      setPhase({ kind: 'failed', message: describe(error), datasetId });
    } finally {
      handle.current = null;
    }
  }

  return (
    <section aria-labelledby="upload-heading" className="panel">
      <h2 id="upload-heading">Upload a CSV file</h2>
      <form onSubmit={(event) => void upload(event)}>
        <label htmlFor="upload-file">CSV file</label>
        <input
          id="upload-file"
          type="file"
          accept=".csv,text/csv"
          disabled={busy}
          onChange={(event) => {
            setFile(event.target.files?.[0] ?? null);
            setPhase({ kind: 'idle' });
          }}
        />
        {file && (
          <p>
            {file.name}, {formatBytes(file.size)}
          </p>
        )}
        <div className="actions">
          <button type="submit" disabled={file === null || busy}>
            Upload
          </button>
          {phase.kind === 'transferring' && (
            <button type="button" onClick={() => handle.current?.cancel()}>
              Cancel upload
            </button>
          )}
        </div>
      </form>
      <UploadProgress phase={phase} />
    </section>
  );
}

function UploadProgress({ phase }: { readonly phase: Phase }) {
  switch (phase.kind) {
    case 'idle':
      return null;
    case 'initializing':
      return <p role="status">Creating the dataset…</p>;
    case 'transferring': {
      const { progress } = phase;
      if (progress === null) {
        return <p role="status">Starting the transfer…</p>;
      }
      const value = percent(progress.sentBytes, progress.totalBytes);
      const text = `Sent ${formatBytes(progress.sentBytes)} of ${formatBytes(progress.totalBytes)} (${String(value)}%)`;
      return (
        <div>
          <progress max={100} value={value} aria-label="Upload transfer progress" aria-valuetext={text} />
          <p role="status">
            {text}
            {value === 100 && '. Waiting for the server to verify and record the file…'}
          </p>
        </div>
      );
    }
    case 'staged':
      return (
        <p role="status">
          Staged <strong>{phase.upload.safeFilename}</strong>: {formatBytes(phase.upload.sizeBytes)}, SHA-256{' '}
          <code>{phase.upload.sha256Checksum}</code>. It is ready to process.
        </p>
      );
    case 'failed':
      return (
        <p role="alert">
          {phase.message}
          {phase.datasetId !== null && ' Check the dataset status for what the server recorded.'}
        </p>
      );
  }
}

function describe(error: unknown): string {
  if (error instanceof UploadCancelledError) {
    return 'The upload was cancelled.';
  }
  if (error instanceof UploadNetworkError || error instanceof TypeError) {
    return 'The backend did not answer, so the result is unknown.';
  }
  if (error instanceof ApiError) {
    return error.message;
  }
  return 'The upload failed unexpectedly.';
}
