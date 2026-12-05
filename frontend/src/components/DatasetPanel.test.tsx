import { act, fireEvent, render, screen } from '@testing-library/react';
import { beforeAll, describe, expect, it, vi } from 'vitest';

import type { StatusResponse } from '../types/api.ts';
import { DatasetPanel } from './DatasetPanel.tsx';
import { urlOf } from '../test/urlOf.ts';

const ID = '6e0c9db2-39f9-4acd-86d6-3ce521c29af0';
const STAGED: StatusResponse = {
  datasetId: ID,
  uploadState: 'STAGED',
  disposition: 'NONE',
  jobId: null,
  jobState: null,
  storageTier: null,
  currentStep: 'Ready to process',
  lastError: null,
  cleanupPending: false,
};
const COMPLETED: StatusResponse = {
  ...STAGED,
  jobId: 'j1',
  jobState: 'COMPLETED',
  disposition: 'STORED',
  storageTier: 'HOT',
  currentStep: 'Processing completed',
  cleanupPending: true,
};
const EMPTY_PAGE = { items: [], page: 0, size: 10, totalItems: 0, totalPages: 0 };

beforeAll(() => {
  globalThis.ResizeObserver = class {
    observe(): void {}
    unobserve(): void {}
    disconnect(): void {}
  };
});

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status });
}

/** A fake backend: status answers come from `status()`, Execute from `execute()`. */
function backend(status: () => StatusResponse, execute: () => Promise<Response>) {
  return vi.spyOn(globalThis, 'fetch').mockImplementation((input: RequestInfo | URL) => {
    const url = urlOf(input);
    if (url.endsWith('/execute')) {
      return execute();
    }
    if (url.endsWith('/status')) {
      return Promise.resolve(json(status()));
    }
    return Promise.resolve(json(EMPTY_PAGE));
  });
}

describe('DatasetPanel', () => {
  it('UI-01: after a lost Execute response it shows what the server recorded and does not retry', async () => {
    let current = STAGED;
    const fetchMock = backend(
      () => current,
      () => {
        // The server finished the job, but the response never arrived.
        current = COMPLETED;
        return Promise.reject(new TypeError('Failed to fetch'));
      },
    );
    render(<DatasetPanel datasetId={ID} />);

    fireEvent.click(await screen.findByRole('button', { name: 'Process file' }));

    expect(await screen.findByText(/The response was lost, so the result is unknown here/)).toBeInTheDocument();
    expect(await screen.findByText('Processing completed')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Download CSV' })).toHaveAttribute(
      'href',
      `http://127.0.0.1:8080/api/v1/datasets/${ID}/download`,
    );
    const executes = fetchMock.mock.calls.filter(([url]) => urlOf(url).endsWith('/execute'));
    expect(executes).toHaveLength(1);
    expect(screen.queryByText(/Processing failed/)).not.toBeInTheDocument();
    expect(screen.queryByRole('progressbar')).not.toBeInTheDocument();
  });

  it('shows a failed status read as an observation problem with a manual refresh', async () => {
    const fetchMock = vi
      .spyOn(globalThis, 'fetch')
      .mockImplementation((input: RequestInfo | URL) =>
        urlOf(input).endsWith('/status')
          ? Promise.reject(new TypeError('Failed to fetch'))
          : Promise.resolve(json(EMPTY_PAGE)),
      );
    render(<DatasetPanel datasetId={ID} />);

    expect(await screen.findByText(/This is a problem reading it, not a processing failure/)).toBeInTheDocument();

    fetchMock.mockImplementation((input: RequestInfo | URL) =>
      Promise.resolve(json(urlOf(input).endsWith('/status') ? STAGED : EMPTY_PAGE)),
    );
    await act(async () => {
      fireEvent.click(screen.getAllByRole('button', { name: 'Refresh status' })[0] as HTMLElement);
      await Promise.resolve();
    });
    expect(await screen.findByText('Ready to process')).toBeInTheDocument();
  });

  it('offers download only for a stored dataset and retry only after a failed job', async () => {
    backend(
      () => ({ ...STAGED, jobId: 'j1', jobState: 'FAILED', currentStep: 'Processing failed', lastError: 'The staged file could not be read for validation.' }),
      () => Promise.resolve(json({})),
    );
    render(<DatasetPanel datasetId={ID} />);

    expect(await screen.findByRole('button', { name: 'Retry processing' })).toBeInTheDocument();
    expect(screen.getByText('The staged file could not be read for validation.')).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Download CSV' })).not.toBeInTheDocument();
  });
});
