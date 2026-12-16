import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, describe, expect, it } from 'vitest';

import { ApiClient } from '../../api/client.ts';
import type { Asset, AssetVersion, VersionSchema } from '../../api/types.ts';
import { expectNoAxeViolations } from '../../test/axe.ts';
import { DEFAULT_WORKSPACE, FINANCE_WORKSPACE, FakeSocket, fakeFetch, json, problem, session } from '../../test/fakes.ts';
import { V2App } from '../../V2App.tsx';

const ASSET = '55555555-5555-4555-8555-555555555555';
const ADA = '33333333-3333-4333-8333-333333333333';
const API = `/api/v2/workspaces/${DEFAULT_WORKSPACE}`;

const asset: Asset = {
  assetId: ASSET,
  name: 'Orders 2026',
  description: 'Daily orders',
  type: 'DATASET',
  ownerAccountId: ADA,
  tags: ['daily', 'sales'],
  state: 'ACTIVE',
  availableVersions: 2,
  latestVersionNumber: 2,
  createdAt: '2026-12-12T10:00:00Z',
  updatedAt: '2026-12-12T11:00:00Z',
  deletedAt: null,
  etag: '"etag-1"',
};

function version(number: number, overrides: Partial<AssetVersion> = {}): AssetVersion {
  return {
    versionId: `66666666-6666-4666-8666-00000000000${String(number)}`,
    assetId: ASSET,
    versionNumber: number,
    formatId: 'csv',
    formatOptions: { delimiter: ';', comments: 'hash' },
    schemaId: '77777777-7777-4777-8777-777777777777',
    sizeBytes: 1_500_000,
    sha256: 'a'.repeat(64),
    tier: 'WARM',
    policyId: '88888888-8888-4888-8888-888888888888',
    policyRevision: 3,
    sourceJobId: null,
    state: 'AVAILABLE',
    createdAt: '2026-12-12T10:30:00Z',
    createdBy: ADA,
    deletedAt: null,
    deletedBy: null,
    purgeAfter: null,
    purgedAt: null,
    ...overrides,
  };
}

const schema: VersionSchema = {
  schemaId: '77777777-7777-4777-8777-777777777777',
  formatId: 'csv',
  fingerprint: 'b'.repeat(64),
  fields: [
    { name: 'station', type: 'STRING', nullable: false },
    { name: 'celsius', type: 'NUMBER', nullable: true },
    { name: 'humidity', type: 'INTEGER', nullable: false },
  ],
  change: {
    fromVersionNumber: 1,
    added: [{ name: 'humidity', type: 'INTEGER', nullable: false }],
    removed: [],
    retyped: [{ name: 'celsius', from: 'INTEGER', to: 'NUMBER' }],
    nullability: [{ name: 'celsius', from: false, to: true }],
  },
};

const page = <T,>(items: T[]) => ({ items, page: { number: 0, size: 25, totalItems: items.length, totalPages: 1 } });
const members = page([{ accountId: ADA, username: 'ada', displayName: 'Ada Lovelace', role: 'ADMINISTRATOR', active: true }]);

const noLineage = { rootVersionId: 'v', direction: 'BOTH', depth: 1, truncated: false, nodes: [], edges: [] };

function start(path: string, routes: Parameters<typeof fakeFetch>[0]) {
  window.history.replaceState(null, '', path);
  const fake = fakeFetch({
    'GET /api/v2/session': () => json(200, session()),
    [`GET ${API}/members`]: () => json(200, members),
    [`GET ${API}/asset-tags`]: () => json(200, { items: ['daily', 'sales'] }),
    [`GET ${API}/assets/${ASSET}/quality-rules`]: () => json(200, { ruleSetId: null, revision: 0, rules: [], createdAt: null }),
    [`GET ${API}/assets/${ASSET}/versions/1/quality-reports`]: () => json(200, { items: [] }),
    [`GET ${API}/assets/${ASSET}/versions/2/quality-reports`]: () => json(200, { items: [] }),
    [`GET ${API}/assets/${ASSET}/versions/1/lineage`]: () => json(200, noLineage),
    [`GET ${API}/assets/${ASSET}/versions/2/lineage`]: () => json(200, noLineage),
    [`GET ${API}/exports`]: () => json(200, page([])),
    ...routes,
  });
  const view = render(<V2App api={new ApiClient(fake.fetch)} createSocket={FakeSocket.create} />);
  return { ...fake, ...view };
}

beforeEach(() => {
  FakeSocket.instances = [];
  window.localStorage.clear();
});

describe('the catalog list', () => {
  it('searches and filters assets, and links each to its page', async () => {
    const { calls, container } = start(`/workspaces/${DEFAULT_WORKSPACE}/assets`, {
      [`GET ${API}/assets`]: () => json(200, page([asset])),
    });

    const link = await screen.findByRole('link', { name: 'Orders 2026' });
    expect(link).toHaveAttribute('href', `/workspaces/${DEFAULT_WORKSPACE}/assets/${ASSET}`);
    expect(screen.getByRole('link', { name: 'Catalog' })).toHaveAttribute('aria-current', 'page');
    expect(screen.getByText('Assets found: 1')).toBeInTheDocument();
    expect(screen.getByRole('cell', { name: 'Ada Lovelace' })).toBeInTheDocument();
    await expectNoAxeViolations(container);

    fireEvent.change(screen.getByRole('searchbox', { name: /Search/ }), { target: { value: ' orders ' } });
    fireEvent.click(screen.getByRole('button', { name: 'Search' }));
    fireEvent.change(screen.getByLabelText('Tag'), { target: { value: 'sales' } });
    fireEvent.change(screen.getByLabelText('Owner'), { target: { value: ADA } });
    fireEvent.change(screen.getByLabelText('State'), { target: { value: 'DELETED' } });
    fireEvent.click(screen.getByRole('button', { name: 'Sort by Name' }));

    await waitFor(() => {
      const last = calls.filter((call) => call.path === `${API}/assets`).at(-1);
      const query = new URL(last?.url ?? '', 'http://localhost').searchParams;
      expect(Object.fromEntries(query)).toEqual({
        q: 'orders', tag: 'sales', owner: ADA, state: 'DELETED', sort: 'name,asc', page: '0', size: '25',
      });
    });
    expect(screen.getByRole('columnheader', { name: /Name/ })).toHaveAttribute('aria-sort', 'ascending');

    fireEvent.click(screen.getByRole('link', { name: 'Orders 2026' }));
    expect(window.location.pathname).toBe(`/workspaces/${DEFAULT_WORKSPACE}/assets/${ASSET}`);
  });

  it('creates an asset and opens its page; a taken name is shown at the field', async () => {
    let taken = true;
    const { calls } = start(`/workspaces/${DEFAULT_WORKSPACE}/assets`, {
      [`GET ${API}/assets`]: () => json(200, page([])),
      [`POST ${API}/assets`]: () => (taken ? problem(409, 'ASSET_NAME_TAKEN') : json(201, asset)),
      [`GET ${API}/assets/${ASSET}`]: () => json(200, asset),
      [`GET ${API}/assets/${ASSET}/versions`]: () => json(200, page([])),
    });

    expect(await screen.findByText('No assets yet. Create one, then upload its first version.')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'New asset' }));
    const dialog = screen.getByRole('dialog', { name: 'New asset' });
    expect(within(dialog).getByLabelText('Name')).toHaveFocus();
    fireEvent.change(within(dialog).getByLabelText('Name'), { target: { value: 'Orders 2026' } });
    fireEvent.change(within(dialog).getByLabelText(/^Tags/), { target: { value: 'Sales, daily, sales' } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'New asset' }));

    expect(await within(dialog).findByText('An asset with this name exists in the workspace.')).toBeInTheDocument();
    expect(within(dialog).getByLabelText('Name')).toHaveAttribute('aria-invalid', 'true');

    taken = false;
    fireEvent.click(within(dialog).getByRole('button', { name: 'New asset' }));
    await screen.findByRole('heading', { name: 'Orders 2026' });
    const body = JSON.parse(calls.filter((call) => call.method === 'POST').at(-1)?.init.body as string) as unknown;
    expect(body).toEqual({ name: 'Orders 2026', description: null, tags: ['sales', 'daily'] });
  });

  it('hides creating for a viewer', async () => {
    start(`/workspaces/${FINANCE_WORKSPACE}/assets`, {
      [`GET /api/v2/workspaces/${FINANCE_WORKSPACE}/assets`]: () => json(200, page([])),
    });
    await screen.findByRole('heading', { name: 'Catalog of Finance' });
    expect(screen.queryByRole('button', { name: 'New asset' })).not.toBeInTheDocument();
  });
});

describe('the asset page', () => {
  const deleted = version(1, { state: 'DELETED', deletedAt: '2026-12-12T12:00:00Z', purgeAfter: '2026-12-19T12:00:00Z' });

  it('shows details and versions, and deletes the asset after confirmation with the purge date', async () => {
    let gone = false;
    const { calls, container } = start(`/workspaces/${DEFAULT_WORKSPACE}/assets/${ASSET}`, {
      [`GET ${API}/assets/${ASSET}`]: () =>
        json(200, gone ? { ...asset, state: 'DELETED', deletedAt: '2026-12-12T12:00:00Z' } : asset),
      [`GET ${API}/assets/${ASSET}/versions`]: () => json(200, page([version(2), deleted])),
      [`DELETE ${API}/assets/${ASSET}`]: () => { gone = true; return json(202, { deletedVersions: 1, purgeAfter: '2026-12-19T12:00:00Z' }); },
    });

    await screen.findByRole('heading', { name: 'Orders 2026' });
    expect(await screen.findByRole('link', { name: '2' })).toHaveAttribute('href', `/workspaces/${DEFAULT_WORKSPACE}/assets/${ASSET}/versions/2`);
    expect(screen.getByText('daily, sales')).toBeInTheDocument();
    expect(screen.getAllByRole('cell', { name: '1.5 MB' })).toHaveLength(2);
    expect(screen.getAllByText('Warm')).toHaveLength(2);
    expect(screen.getByText(new Date('2026-12-19T12:00:00Z').toLocaleString())).toBeInTheDocument();
    expect(calls.find((call) => call.path === `${API}/assets/${ASSET}/versions`)?.url).toContain('state=AVAILABLE,DELETED,PURGED');
    await expectNoAxeViolations(container);

    const deleteButton = screen.getByRole('button', { name: 'Delete asset' });
    deleteButton.focus();
    fireEvent.click(deleteButton);
    const dialog = screen.getByRole('dialog', { name: 'Delete asset' });
    expect(dialog).toHaveTextContent('Delete Orders 2026 and its 2 available versions?');
    await expectNoAxeViolations(container);
    fireEvent.keyDown(dialog, { key: 'Escape' });
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(deleteButton).toHaveFocus();
    expect(calls.some((call) => call.method === 'DELETE')).toBe(false);

    fireEvent.click(deleteButton);
    fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Delete asset' }));
    const purge = new Date('2026-12-19T12:00:00Z').toLocaleString();
    expect(await screen.findByText(`Orders 2026 was deleted. Its bytes are purged after ${purge}.`)).toBeInTheDocument();
    expect(await screen.findByText(/This asset was deleted on/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Delete asset' })).not.toBeInTheDocument();
  });

  it('saves edits with If-Match and explains a conflicting change', async () => {
    let stale = true;
    const { calls } = start(`/workspaces/${DEFAULT_WORKSPACE}/assets/${ASSET}`, {
      [`GET ${API}/assets/${ASSET}`]: () => json(200, asset),
      [`GET ${API}/assets/${ASSET}/versions`]: () => json(200, page([])),
      [`PATCH ${API}/assets/${ASSET}`]: () =>
        stale ? problem(409, 'STALE_RESOURCE') : json(200, { ...asset, description: null, tags: ['finance'], etag: '"etag-2"' }),
    });

    fireEvent.click(await screen.findByRole('button', { name: 'Edit details' }));
    const dialog = screen.getByRole('dialog', { name: 'Edit details' });
    fireEvent.change(within(dialog).getByLabelText('Description'), { target: { value: '' } });
    fireEvent.change(within(dialog).getByLabelText(/^Tags/), { target: { value: 'finance' } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Save' }));
    expect(await within(dialog).findByRole('alert')).toHaveTextContent('Someone changed this asset meanwhile.');

    stale = false;
    fireEvent.click(within(dialog).getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('The details of Orders 2026 were saved.')).toBeInTheDocument();
    const patch = calls.filter((call) => call.method === 'PATCH').at(-1);
    const headers = patch?.init.headers as Record<string, string>;
    expect(headers['If-Match']).toBe('"etag-1"');
    expect(headers['Content-Type']).toBe('application/merge-patch+json');
    expect(JSON.parse(patch?.init.body as string)).toEqual({ name: 'Orders 2026', description: null, tags: ['finance'] });
    expect(screen.getByText('finance')).toBeInTheDocument();
  });

  it('uploads a version with its declared dialect and lists the problems of invalid content', async () => {
    let invalid = true;
    const { calls, container } = start(`/workspaces/${DEFAULT_WORKSPACE}/assets/${ASSET}`, {
      [`GET ${API}/assets/${ASSET}`]: () => json(200, asset),
      [`GET ${API}/assets/${ASSET}/versions`]: () => json(200, page([])),
      [`POST ${API}/assets/${ASSET}/versions`]: () =>
        invalid
          ? problem(422, 'CONTENT_INVALID', {
              issues: [{ code: 'INCONSISTENT_COLUMNS', severity: 'ERROR', message: 'A record has a different number of fields than the header.', line: 3 }],
              issuesTruncated: true,
            })
          : json(201, version(3)),
    });

    fireEvent.click(await screen.findByRole('button', { name: 'Upload version' }));
    const dialog = screen.getByRole('dialog', { name: 'Upload version' });
    const file = new File(['# note\nid;x\n1;2\n'], 'orders.tsv', { type: 'text/tab-separated-values' });
    fireEvent.change(within(dialog).getByLabelText('File'), { target: { files: [file] } });
    expect(within(dialog).getByLabelText('Format')).toHaveValue('csv');
    expect(within(dialog).getByLabelText('Delimiter')).toHaveValue('tab');
    fireEvent.change(within(dialog).getByLabelText('Delimiter'), { target: { value: ';' } });
    fireEvent.change(within(dialog).getByLabelText('Comment lines'), { target: { value: 'hash' } });
    await expectNoAxeViolations(container);
    fireEvent.click(within(dialog).getByRole('button', { name: 'Upload' }));

    const alert = await within(dialog).findByRole('alert');
    expect(alert).toHaveTextContent('Line 3: A record has a different number of fields than the header.');
    expect(alert).toHaveTextContent('More problems were found than are shown.');
    const upload = calls.find((call) => call.method === 'POST');
    expect(upload?.url).toContain('format=csv&delimiter=%3B&comments=hash');
    expect((upload?.init.headers as Record<string, string>)['Content-Type']).toBe('application/octet-stream');
    expect((upload?.init.headers as Record<string, string>)['Idempotency-Key']).toBeUndefined();
    expect(upload?.init.body).toBe(file);

    invalid = false;
    fireEvent.change(within(dialog).getByLabelText('Format'), { target: { value: 'json' } });
    expect(within(dialog).queryByLabelText('Delimiter')).not.toBeInTheDocument();
    fireEvent.click(within(dialog).getByRole('button', { name: 'Upload' }));
    expect(await screen.findByText('Version 3 of Orders 2026 was created.')).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(calls.filter((call) => call.method === 'POST').at(-1)?.url).toMatch(/\?format=json$/);
  });

  it('asks for a file before uploading', async () => {
    start(`/workspaces/${DEFAULT_WORKSPACE}/assets/${ASSET}`, {
      [`GET ${API}/assets/${ASSET}`]: () => json(200, asset),
      [`GET ${API}/assets/${ASSET}/versions`]: () => json(200, page([])),
    });
    fireEvent.click(await screen.findByRole('button', { name: 'Upload version' }));
    fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Upload' }));
    expect(await screen.findByText('Choose a file to upload.')).toBeInTheDocument();
    expect(screen.getByLabelText('File')).toHaveAttribute('aria-invalid', 'true');
  });
});

describe('the version page', () => {
  const path = `/workspaces/${DEFAULT_WORKSPACE}/assets/${ASSET}/versions/2`;

  it('shows schema, changes and integrity details, and deletes after confirmation with the purge date', async () => {
    let current = version(2);
    const { container } = start(path, {
      [`GET ${API}/assets/${ASSET}`]: () => json(200, asset),
      [`GET ${API}/assets/${ASSET}/versions/2`]: () => json(200, current),
      [`GET ${API}/assets/${ASSET}/versions/2/schema`]: () => json(200, schema),
      [`DELETE ${API}/assets/${ASSET}/versions/2`]: () => {
        current = version(2, { state: 'DELETED', purgeAfter: '2026-12-19T12:00:00Z' });
        return json(202, { deletedVersions: 1, purgeAfter: '2026-12-19T12:00:00Z' });
      },
    });

    await screen.findByRole('heading', { name: 'Orders 2026, version 2' });
    expect(screen.getByText('Delimiter: Semicolon (;); Comment lines: Lines starting with # before the header')).toBeInTheDocument();
    expect(screen.getByText('a'.repeat(64))).toBeInTheDocument();
    expect(screen.getByText('1.5 MB (1,500,000 B)')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Download' })).toHaveAttribute('href', `${API}/assets/${ASSET}/versions/2/content`);
    expect(await screen.findByRole('cell', { name: 'humidity' })).toBeInTheDocument();
    expect(screen.getByText('Changes since version 1')).toBeInTheDocument();
    expect(screen.getByText('Added: humidity (INTEGER)')).toBeInTheDocument();
    expect(screen.getByText('Type changed: celsius from INTEGER to NUMBER')).toBeInTheDocument();
    expect(screen.getByText('Empty values now found: celsius')).toBeInTheDocument();
    await expectNoAxeViolations(container);

    fireEvent.click(screen.getByRole('button', { name: 'Delete version 2' }));
    const dialog = screen.getByRole('dialog', { name: 'Delete version 2' });
    expect(dialog).toHaveTextContent('Its bytes are kept for the retention period and then purged');
    fireEvent.click(within(dialog).getByRole('button', { name: 'Delete version 2' }));
    const purge = new Date('2026-12-19T12:00:00Z').toLocaleString();
    expect(await screen.findByText(`Version 2 was deleted. Its bytes are purged after ${purge}.`)).toBeInTheDocument();
    expect(await screen.findByText('Purged after')).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Download' })).not.toBeInTheDocument();
  });

  it('shows a version not found, and a first version without changes', async () => {
    start(path, {
      [`GET ${API}/assets/${ASSET}`]: () => json(200, asset),
      [`GET ${API}/assets/${ASSET}/versions/2`]: () => problem(404, 'ASSET_VERSION_NOT_FOUND'),
    });
    expect(await screen.findByRole('alert')).toHaveTextContent('The version does not exist.');
  });

  it('says when a version is the first schema of the asset', async () => {
    start(`/workspaces/${DEFAULT_WORKSPACE}/assets/${ASSET}/versions/1`, {
      [`GET ${API}/assets/${ASSET}`]: () => json(200, asset),
      [`GET ${API}/assets/${ASSET}/versions/1`]: () => json(200, version(1)),
      [`GET ${API}/assets/${ASSET}/versions/1/schema`]: () => json(200, { ...schema, change: null }),
    });
    expect(await screen.findByText('This is the first schema of the asset.')).toBeInTheDocument();
  });
});
