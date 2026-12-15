import { act, fireEvent, render, screen, within } from '@testing-library/react';
import { beforeEach, describe, expect, it } from 'vitest';

import { ApiClient } from '../api/client.ts';
import type { Overview } from '../api/types.ts';
import { expectNoAxeViolations } from '../test/axe.ts';
import { DEFAULT_WORKSPACE, FakeSocket, fakeFetch, json, session } from '../test/fakes.ts';
import { V2App } from '../V2App.tsx';

const API = `/api/v2/workspaces/${DEFAULT_WORKSPACE}`;
const REQUEST = '77777777-7777-4777-8777-777777777777';
const page = <T,>(items: T[]) => ({ items, page: { number: 0, size: 5, totalItems: items.length, totalPages: 1 } });

function overview(overrides: Partial<Overview> = {}): Overview {
  return {
    asOf: '2026-12-15T12:00:00Z',
    days: 7,
    assets: 12,
    availableVersions: 30,
    storageBytes: 1_500_000,
    ingestion: { completed: 9, quarantined: 2, failed: 1 },
    jobs: [
      { kind: 'EXPORT', succeeded: 3, failed: 0, recoveryRequired: 0, cancelled: 1 },
      { kind: 'INGESTION', succeeded: 11, failed: 1, recoveryRequired: 1, cancelled: 0 },
    ],
    quality: { passed: 8, failed: 1, error: 0 },
    health: 'UP',
    ...overrides,
  };
}

function start(routes: Parameters<typeof fakeFetch>[0]) {
  window.history.replaceState(null, '', `/workspaces/${DEFAULT_WORKSPACE}`);
  const fake = fakeFetch({ 'GET /api/v2/session': () => json(200, session()), ...routes });
  const view = render(<V2App api={new ApiClient(fake.fetch)} createSocket={FakeSocket.create} />);
  return { ...fake, ...view };
}

const lists = {
  [`GET ${API}/ingestion-requests`]: () => json(200, page([{
    requestId: REQUEST, connectorId: 'file-upload', assetId: 'a', newAsset: true, targetAssetName: 'Orders',
    originalFilename: 'orders.csv', declaredSizeBytes: 10, formatId: 'csv', formatOptions: {}, uploadState: 'STAGED',
    sizeBytes: 10, sha256: 'a'.repeat(64), disposition: 'QUARANTINED', jobId: 'j', jobState: 'SUCCEEDED',
    resultVersionId: null, quarantineExpiresAt: null, issues: [], issuesTruncated: false,
    createdAt: '2026-12-15T10:00:00Z', updatedAt: '2026-12-15T10:00:01Z',
  }])),
  [`GET ${API}/jobs`]: () => json(200, page([{
    jobId: 'j2', kind: 'INGESTION', subjectId: REQUEST, state: 'FAILED', step: null, attemptCount: 3, maxAttempts: 3,
    nextAttemptAt: null, cancelRequested: false, failureCode: 'STORAGE_UNAVAILABLE', safeDiagnostic: null,
    createdBy: null, createdAt: '2026-12-15T09:00:00Z', updatedAt: '2026-12-15T09:01:00Z', finishedAt: '2026-12-15T09:01:00Z',
  }])),
};

beforeEach(() => {
  FakeSocket.instances = [];
  window.localStorage.clear();
});

describe('the overview', () => {
  it('shows assets, storage, outcomes, recent ingestion, failures and health', async () => {
    let served = overview();
    const { calls, container } = start({ [`GET ${API}/overview`]: () => json(200, served), ...lists });

    expect(await screen.findByText('Application health: Up')).toBeInTheDocument();
    const totals = screen.getByRole('region', { name: 'Assets and storage' });
    expect(within(totals).getByText('Assets').nextSibling).toHaveTextContent('12');
    expect(within(totals).getByText('Available versions').nextSibling).toHaveTextContent('30');
    expect(within(totals).getByText('Storage used by versions').nextSibling).toHaveTextContent('1.5 MB');
    const ingestion = screen.getByRole('region', { name: 'Ingestion, last 7 days' });
    expect(within(ingestion).getByText('Quarantined').nextSibling).toHaveTextContent('2');
    expect(within(screen.getByRole('region', { name: 'Quality results, last 7 days' })).getByText('Passed').nextSibling)
      .toHaveTextContent('8');
    const jobs = within(screen.getByRole('table', { name: 'Jobs, last 7 days' })).getAllByRole('row');
    expect(jobs[1]).toHaveTextContent('Export');
    expect(jobs[2]).toHaveTextContent('Ingestion');
    expect(screen.getByRole('link', { name: 'orders.csv' }))
      .toHaveAttribute('href', `/workspaces/${DEFAULT_WORKSPACE}/ingestion/${REQUEST}`);
    expect(screen.getByText('STORAGE_UNAVAILABLE')).toBeInTheDocument();
    expect(calls.some((call) => call.url.includes('/jobs?state=FAILED&size=5'))).toBe(true);
    await expectNoAxeViolations(container);

    // Another period, and a reload when an event arrives.
    served = overview({ days: 30 });
    fireEvent.change(screen.getByLabelText('Period'), { target: { value: '30' } });
    expect(await screen.findByRole('region', { name: 'Ingestion, last 30 days' })).toBeInTheDocument();
    expect(calls.some((call) => call.url.endsWith('/overview?days=30'))).toBe(true);
    served = overview({ days: 30, health: 'DOWN' });
    act(() => {
      FakeSocket.latest().open();
      FakeSocket.latest().receive({ type: 'event', event: { eventId: 'e1', type: 'catalog.asset.registered', sequence: 3,
        occurredAt: '2026-12-15T12:00:00Z', workspaceId: DEFAULT_WORKSPACE, correlationId: 'c', subject: null, data: {} } });
    });
    expect(await screen.findByText('Application health: Down')).toBeInTheDocument();
  });

  it('shows empty periods plainly', async () => {
    start({
      [`GET ${API}/overview`]: () => json(200, overview({ assets: 0, jobs: [] })),
      [`GET ${API}/ingestion-requests`]: () => json(200, page([])),
      [`GET ${API}/jobs`]: () => json(200, page([])),
    });
    expect(await screen.findByText('No jobs finished in this period.')).toBeInTheDocument();
    expect(screen.getByText('Nothing ingested yet.')).toBeInTheDocument();
    expect(screen.getByText('No failed jobs.')).toBeInTheDocument();
  });
});
