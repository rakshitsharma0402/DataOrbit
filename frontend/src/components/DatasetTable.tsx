import { useCallback, useState } from 'react';

import { listDatasets } from '../api/client.ts';
import type { DatasetResponse } from '../types/api.ts';
import { formatBytes, formatInstant } from './format.ts';
import { Pager } from './Pager.tsx';
import { usePagedList } from './usePagedList.ts';

export const DATASET_PAGE_SIZE = 10;

interface DatasetTableProps {
  readonly selected: string | null;
  readonly onSelect: (datasetId: string) => void;
  /** Changes whenever the inventory should be read again. */
  readonly version: string;
}

/** The dataset inventory, newest first, paged by the backend. */
export function DatasetTable({ selected, onSelect, version }: DatasetTableProps) {
  const [page, setPage] = useState(0);
  const [reloads, setReloads] = useState(0);
  const load = useCallback(
    (p: number, signal: AbortSignal) => listDatasets(p, DATASET_PAGE_SIZE, signal),
    [],
  );
  const read = usePagedList<DatasetResponse>(load, page, `${version}|${String(reloads)}`);

  return (
    <section aria-labelledby="datasets-heading" className="panel">
      <h2 id="datasets-heading">Datasets</h2>
      <button type="button" onClick={() => { setReloads((n) => n + 1); }}>
        Refresh list
      </button>
      {read.kind === 'loading' && <p role="status">Loading datasets…</p>}
      {read.kind === 'unavailable' && (
        <p role="alert">Could not read the dataset list from the server. Try refreshing.</p>
      )}
      {read.kind === 'loaded' && read.page.items.length === 0 && <p>No datasets yet. Upload a CSV file to start.</p>}
      {read.kind === 'loaded' && read.page.items.length > 0 && (
        <>
          <table>
            <caption className="visually-hidden">Datasets, newest first</caption>
            <thead>
              <tr>
                <th scope="col">File</th>
                <th scope="col">Size</th>
                <th scope="col">Upload</th>
                <th scope="col">Outcome</th>
                <th scope="col">Tier</th>
                <th scope="col">Created</th>
                <th scope="col">
                  <span className="visually-hidden">Select</span>
                </th>
              </tr>
            </thead>
            <tbody>
              {read.page.items.map((dataset) => (
                <tr key={dataset.datasetId} className={dataset.datasetId === selected ? 'selected' : undefined}>
                  <td>{dataset.originalFilename}</td>
                  <td>{formatBytes(dataset.sizeBytes ?? dataset.declaredSizeBytes)}</td>
                  <td>{dataset.uploadState}</td>
                  <td>{dataset.disposition}</td>
                  <td>{dataset.storageTier ?? '—'}</td>
                  <td>{formatInstant(dataset.createdAt)}</td>
                  <td>
                    <button
                      type="button"
                      aria-label={`Show ${dataset.originalFilename}`}
                      aria-pressed={dataset.datasetId === selected}
                      onClick={() => { onSelect(dataset.datasetId); }}
                    >
                      Show
                    </button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
          <Pager label="Datasets" page={page} totalPages={read.page.totalPages} onPage={setPage} />
        </>
      )}
    </section>
  );
}
