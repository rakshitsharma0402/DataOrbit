import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';

import { DatasetHistory } from './DatasetHistory.tsx';
import { DatasetTable } from './DatasetTable.tsx';
import { urlOf } from '../test/urlOf.ts';

const ID = '6e0c9db2-39f9-4acd-86d6-3ce521c29af0';

function json(body: unknown): Response {
  return new Response(JSON.stringify(body), { status: 200 });
}

function page(items: unknown[], pageNumber: number, totalPages: number) {
  return { items, page: pageNumber, size: 10, totalItems: totalPages * 10, totalPages };
}

const dataset = {
  datasetId: ID,
  originalFilename: 'sales.csv',
  safeFilename: 'sales.csv',
  declaredSizeBytes: 1200,
  sizeBytes: 1200,
  sha256Checksum: 'ab'.repeat(32),
  uploadState: 'STAGED',
  disposition: 'STORED',
  storageTier: 'HOT',
  quarantineExpiresAt: null,
  createdAt: '2026-12-05T10:00:00Z',
  updatedAt: '2026-12-05T10:00:01Z',
};

describe('DatasetTable', () => {
  it('lists datasets, pages through the backend and selects one', async () => {
    const fetchMock = vi
      .spyOn(globalThis, 'fetch')
      .mockResolvedValueOnce(json(page([dataset], 0, 2)))
      .mockResolvedValueOnce(json(page([{ ...dataset, datasetId: 'other', originalFilename: 'old.csv' }], 1, 2)));
    const onSelect = vi.fn();
    render(<DatasetTable selected={null} onSelect={onSelect} version="0" />);

    fireEvent.click(await screen.findByRole('button', { name: 'Show sales.csv' }));
    expect(onSelect).toHaveBeenCalledWith(ID);
    expect(screen.getByText('1.20 kB')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Next' }));
    expect(await screen.findByText('old.csv')).toBeInTheDocument();
    expect(urlOf(fetchMock.mock.calls[1]?.[0])).toContain('/api/v1/datasets?page=1&size=10');
  });
});

describe('DatasetHistory', () => {
  it('shows each attempt and the events in order', async () => {
    vi.spyOn(globalThis, 'fetch').mockImplementation((input: RequestInfo | URL) => {
      const url = urlOf(input);
      if (url.includes('/jobs')) {
        return Promise.resolve(
          json(
            page(
              [
                {
                  jobId: 'j1',
                  datasetId: ID,
                  state: 'FAILED',
                  storageTier: null,
                  classifiedSizeBytes: null,
                  policyId: null,
                  diagnostic: 'Processing was interrupted by a restart before any copy was made. The staged file was kept.',
                  createdAt: '2026-12-05T10:00:00Z',
                  updatedAt: '2026-12-05T10:00:01Z',
                  finishedAt: '2026-12-05T10:00:01Z',
                },
              ],
              0,
              1,
            ),
          ),
        );
      }
      return Promise.resolve(
        json(
          page(
            [
              { eventId: 'e1', sequence: 1, jobId: null, type: 'DATASET_INITIALIZED', occurredAt: '2026-12-05T09:59:00Z', payload: null },
              { eventId: 'e2', sequence: 2, jobId: 'j1', type: 'JOB_FAILED', occurredAt: '2026-12-05T10:00:01Z', payload: { from: 'VALIDATING' } },
            ],
            0,
            1,
          ),
        ),
      );
    });
    render(<DatasetHistory datasetId={ID} version="v1" />);

    expect(await screen.findByText(/interrupted by a restart/)).toBeInTheDocument();
    const events = await screen.findAllByRole('listitem');
    expect(events.map((item) => item.querySelector('strong')?.textContent)).toEqual(['DATASET_INITIALIZED', 'JOB_FAILED']);
    expect(screen.getByText(/"from":"VALIDATING"/)).toBeInTheDocument();
  });
});
