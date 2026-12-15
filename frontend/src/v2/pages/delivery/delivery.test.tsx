import { fireEvent, render, screen, within } from '@testing-library/react';
import { beforeEach, describe, expect, it } from 'vitest';

import { ApiClient } from '../../api/client.ts';
import type { Asset, AssetVersion, Export } from '../../api/types.ts';
import { expectNoAxeViolations } from '../../test/axe.ts';
import { DEFAULT_WORKSPACE, FINANCE_WORKSPACE, FakeSocket, fakeFetch, json, session } from '../../test/fakes.ts';
import { V2App } from '../../V2App.tsx';

const ASSET = '55555555-5555-4555-8555-555555555555';
const ADA = '33333333-3333-4333-8333-333333333333';
const VERSION = '66666666-6666-4666-8666-000000000002';
const JOB = '99999999-9999-4999-8999-999999999999';

const api = (workspace: string) => `/api/v2/workspaces/${workspace}`;
const API = api(DEFAULT_WORKSPACE);
const page = <T,>(items: T[]) => ({ items, page: { number: 0, size: 25, totalItems: items.length, totalPages: 1 } });

function exported(overrides: Partial<Export> = {}): Export {
  return {
    exportId: 'aaaaaaaa-aaaa-4aaa-8aaa-000000000001',
    assetId: ASSET,
    assetName: 'Orders 2026',
    versionId: VERSION,
    versionNumber: 2,
    destination: 'FILE',
    filename: 'orders-2026-v2.csv',
    state: 'COMPLETED',
    jobId: JOB,
    jobState: 'SUCCEEDED',
    sizeBytes: 1_500_000,
    sha256: 'c'.repeat(64),
    failureCode: null,
    createdBy: ADA,
    createdAt: '2026-12-15T10:00:00Z',
    finishedAt: '2026-12-15T10:00:02Z',
    ...overrides,
  };
}

function asset(): Asset {
  return {
    assetId: ASSET, name: 'Orders 2026', description: null, type: 'DATASET', ownerAccountId: ADA, tags: [],
    state: 'ACTIVE', availableVersions: 1, latestVersionNumber: 2, createdAt: '2026-12-12T10:00:00Z',
    updatedAt: '2026-12-12T11:00:00Z', deletedAt: null, etag: '"etag-1"',
  };
}

function version(): AssetVersion {
  return {
    versionId: VERSION, assetId: ASSET, versionNumber: 2, formatId: 'csv', formatOptions: {},
    schemaId: null, sizeBytes: 1_500_000, sha256: 'a'.repeat(64), tier: 'WARM',
    policyId: '88888888-8888-4888-8888-888888888888', policyRevision: 3, sourceJobId: null, state: 'AVAILABLE',
    createdAt: '2026-12-12T10:30:00Z', createdBy: ADA, deletedAt: null, deletedBy: null, purgeAfter: null, purgedAt: null,
  };
}

function start(path: string, routes: Parameters<typeof fakeFetch>[0]) {
  window.history.replaceState(null, '', path);
  const fake = fakeFetch({
    'GET /api/v2/session': () => json(200, session()),
    ...routes,
  });
  const view = render(<V2App api={new ApiClient(fake.fetch)} createSocket={FakeSocket.create} />);
  return { ...fake, ...view };
}

function versionRoutes(workspace: string, exports: () => Export[]) {
  const base = api(workspace);
  return {
    [`GET ${base}/members`]: () => json(200, page([])),
    [`GET ${base}/assets/${ASSET}`]: () => json(200, asset()),
    [`GET ${base}/assets/${ASSET}/versions/2`]: () => json(200, version()),
    [`GET ${base}/assets/${ASSET}/quality-rules`]: () => json(200, { ruleSetId: null, revision: 0, rules: [], createdAt: null }),
    [`GET ${base}/assets/${ASSET}/versions/2/quality-reports`]: () => json(200, { items: [] }),
    [`GET ${base}/assets/${ASSET}/versions/2/lineage`]: () =>
      json(200, { rootVersionId: VERSION, direction: 'BOTH', depth: 1, truncated: false, nodes: [], edges: [] }),
    [`GET ${base}/exports`]: () => json(200, page(exports())),
  };
}

beforeEach(() => {
  FakeSocket.instances = [];
  window.localStorage.clear();
});

describe('the delivery history', () => {
  it('lists exports with destination, status, size and checksum, and downloads only completed ones', async () => {
    const { calls, container } = start(`/workspaces/${DEFAULT_WORKSPACE}/delivery`, {
      [`GET ${API}/exports`]: () => json(200, page([
        exported(),
        exported({
          exportId: 'aaaaaaaa-aaaa-4aaa-8aaa-000000000002', state: 'FAILED', jobState: 'SUCCEEDED',
          sizeBytes: null, sha256: null, failureCode: 'STORED_OBJECT_CHANGED',
        }),
        exported({
          exportId: 'aaaaaaaa-aaaa-4aaa-8aaa-000000000003', state: 'REQUESTED', jobState: 'RUNNING',
          sizeBytes: null, sha256: null, finishedAt: null,
        }),
      ])),
    });

    expect(await screen.findByRole('heading', { level: 1, name: 'Delivery history' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Delivery' })).toHaveAttribute('aria-current', 'page');
    const download = await screen.findByRole('link', { name: 'Download orders-2026-v2.csv' });
    expect(download).toHaveAttribute('href', `${API}/exports/aaaaaaaa-aaaa-4aaa-8aaa-000000000001/content`);
    expect(screen.getAllByRole('link', { name: 'Download orders-2026-v2.csv' })).toHaveLength(1);
    expect(screen.getAllByRole('link', { name: 'Orders 2026, version 2' })[0])
      .toHaveAttribute('href', `/workspaces/${DEFAULT_WORKSPACE}/assets/${ASSET}/versions/2`);
    expect(screen.getByText('Delivered')).toBeInTheDocument();
    expect(screen.getByText('Failed')).toBeInTheDocument();
    expect(screen.getByText('The stored bytes no longer match their checksum.', { exact: false })).toBeInTheDocument();
    expect(screen.getByText('c'.repeat(64))).toBeInTheDocument();
    expect(screen.getByText(/^1.5 MB/)).toBeInTheDocument();
    expect(calls.some((call) => call.url.includes('/exports?page=0&size=25'))).toBe(true);
    await expectNoAxeViolations(container);
  });

  it('shows an empty history', async () => {
    start(`/workspaces/${DEFAULT_WORKSPACE}/delivery`, { [`GET ${API}/exports`]: () => json(200, page([])) });
    expect(await screen.findByText('No exports yet. Export a version from its page.')).toBeInTheDocument();
  });
});

describe('exporting from the version page', () => {
  it('requests a file export and shows it among the version exports', async () => {
    let exports: Export[] = [];
    const { calls, container } = start(`/workspaces/${DEFAULT_WORKSPACE}/assets/${ASSET}/versions/2`, {
      ...versionRoutes(DEFAULT_WORKSPACE, () => exports),
      [`POST ${API}/assets/${ASSET}/versions/2/exports`]: () => {
        exports = [exported({ state: 'REQUESTED', jobState: 'QUEUED', sizeBytes: null, sha256: null, finishedAt: null })];
        return json(202, exports[0]);
      },
    });

    expect(await screen.findByRole('heading', { name: 'Exports' })).toBeInTheDocument();
    expect(await screen.findByText('No exports yet. Export a version from its page.')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Delivery history' })).toHaveAttribute('href', `/workspaces/${DEFAULT_WORKSPACE}/delivery`);
    expect(calls.some((call) => call.url.includes(`/exports?versionId=${VERSION}&size=10`))).toBe(true);

    fireEvent.click(screen.getByRole('button', { name: 'Export' }));
    const dialog = screen.getByRole('dialog', { name: 'Export Orders 2026, version 2' });
    expect(within(dialog).getByLabelText(/Destination/)).toHaveValue('FILE');
    await expectNoAxeViolations(container);
    fireEvent.click(within(dialog).getByRole('button', { name: 'Export' }));

    expect(await screen.findByText('Export requested.')).toBeInTheDocument();
    const post = calls.find((call) => call.method === 'POST');
    expect(post?.init.body).toBe(JSON.stringify({ destination: 'FILE' }));
    expect(await screen.findByText('Queued')).toBeInTheDocument();
  });

  it('offers no export to a viewer', async () => {
    start(`/workspaces/${FINANCE_WORKSPACE}/assets/${ASSET}/versions/2`, versionRoutes(FINANCE_WORKSPACE, () => []));
    expect(await screen.findByRole('heading', { name: 'Exports' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Export' })).not.toBeInTheDocument();
  });
});
