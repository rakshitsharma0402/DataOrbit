import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, describe, expect, it } from 'vitest';

import { ApiClient } from '../../api/client.ts';
import type { Asset, LineageEdge, LineageGraphBody, LineageNode } from '../../api/types.ts';
import { expectNoAxeViolations } from '../../test/axe.ts';
import { DEFAULT_WORKSPACE, FakeSocket, fakeFetch, json, problem, session } from '../../test/fakes.ts';
import { V2App } from '../../V2App.tsx';
import { layoutLineage } from './lineageLayout.ts';

const API = `/api/v2/workspaces/${DEFAULT_WORKSPACE}`;
const ORDERS = '55555555-5555-4555-8555-555555555555';
const NORTH = '66666666-6666-4666-8666-666666666666';
const REPORT = '77777777-7777-4777-8777-777777777777';

function node(versionId: string, assetId: string, assetName: string, overrides: Partial<LineageNode> = {}): LineageNode {
  return { versionId, assetId, assetName, versionNumber: 1, formatId: 'csv', state: 'AVAILABLE',
    createdAt: '2026-12-15T08:00:00Z', ...overrides };
}

function edge(edgeId: string, source: string | null, target: string, overrides: Partial<LineageEdge> = {}): LineageEdge {
  return {
    edgeId, sourceVersionId: source, sourceLabel: source === null ? 'file-upload: orders.csv' : null, targetVersionId: target,
    relation: source === null ? 'INGESTED_FROM' : 'DERIVED_FROM', jobId: 'aaaaaaaa-1111-4111-8111-111111111111',
    pipelineVersionId: source === null ? null : 'pv', nodeId: source === null ? null : 'save', recordedAt: '2026-12-15T08:00:00Z',
    ...overrides,
  };
}

/** orders v1 was ingested from a file; north-orders v1 was derived from it; report v1 from north-orders. */
const GRAPH: LineageGraphBody = {
  rootVersionId: 'v-north', direction: 'BOTH', depth: 5, truncated: false,
  nodes: [
    node('v-north', NORTH, 'north-orders'),
    node('v-orders', ORDERS, 'orders', { state: 'DELETED' }),
    node('v-report', REPORT, 'report', { formatId: 'parquet' }),
  ],
  edges: [
    edge('e1', 'v-orders', 'v-north'),
    edge('e2', null, 'v-orders'),
    edge('e3', 'v-north', 'v-report', { nodeId: 'summarise' }),
  ],
};

const asset: Asset = {
  assetId: NORTH, name: 'north-orders', type: 'DATASET', description: null, ownerAccountId: null, tags: [], state: 'ACTIVE',
  availableVersions: 1, latestVersionNumber: 1, createdAt: '2026-12-15T08:00:00Z', updatedAt: '2026-12-15T08:00:00Z',
  deletedAt: null, etag: '"1"',
};

function start(path: string, routes: Parameters<typeof fakeFetch>[0]) {
  window.history.replaceState(null, '', path);
  const fake = fakeFetch({ 'GET /api/v2/session': () => json(200, session()), ...routes });
  const view = render(<V2App api={new ApiClient(fake.fetch)} createSocket={FakeSocket.create} />);
  return { ...fake, ...view };
}

beforeEach(() => {
  FakeSocket.instances = [];
  window.localStorage.clear();
});

describe('the lineage layout', () => {
  it('puts sources left of the root, results right of it, and an external source before its version', () => {
    const { boxes, lines, columns } = layoutLineage(GRAPH);
    const column = (key: string) => boxes.find((box) => box.key === key)?.column;
    expect(column('external:e2')).toBe(0);
    expect(column('v-orders')).toBe(1);
    expect(column('v-north')).toBe(2);
    expect(column('v-report')).toBe(3);
    expect(columns).toBe(4);
    expect(boxes.find((box) => box.root)?.key).toBe('v-north');
    expect(lines).toContainEqual(expect.objectContaining({ from: 'external:e2', to: 'v-orders' }));
  });
});

describe('the lineage page', () => {
  it('draws the graph with keyboard links and a text alternative, and shows deleted versions as such', async () => {
    const { container, calls } = start(`/workspaces/${DEFAULT_WORKSPACE}/assets/${NORTH}/versions/1/lineage`, {
      [`GET ${API}/assets/${NORTH}`]: () => json(200, asset),
      [`GET ${API}/assets/${NORTH}/versions/1/lineage`]: () => json(200, GRAPH),
    });

    await screen.findByRole('heading', { name: 'Lineage of north-orders, version 1' });
    expect(screen.getByRole('link', { name: 'Catalog' })).toHaveAttribute('aria-current', 'page');
    const canvas = within(container.querySelector<HTMLElement>('.do-graph__canvas') ?? container);
    const orders = canvas.getByRole('link', { name: 'orders, version 1 (Deleted)' });
    expect(orders).toHaveAttribute('href', `/workspaces/${DEFAULT_WORKSPACE}/assets/${ORDERS}/versions/1`);
    expect(canvas.getByRole('link', { name: 'report, version 1 (Available)' })).toBeInTheDocument();
    expect(container.querySelector('.do-graph__box--gone')).not.toBeNull();

    const text = within(container.querySelector<HTMLElement>('.do-graph__text') ?? container);
    const items = text.getAllByRole('listitem').map((item) => item.textContent);
    expect(items).toEqual([
      'north-orders, version 1 (Available) was derived from orders, version 1 (Deleted) by pipeline node save (job aaaaaaaa).',
      'orders, version 1 (Deleted) was ingested from file-upload: orders.csv (job aaaaaaaa).',
      'report, version 1 (Available) was derived from north-orders, version 1 (Available) by pipeline node summarise (job aaaaaaaa).',
    ]);

    orders.focus();
    expect(document.activeElement).toBe(orders);
    await expectNoAxeViolations(container);

    fireEvent.change(screen.getByLabelText('Direction'), { target: { value: 'UPSTREAM' } });
    fireEvent.change(screen.getByLabelText('Steps away'), { target: { value: '2' } });
    await waitFor(() => {
      expect(calls.map((call) => call.url)).toContain(`${API}/assets/${NORTH}/versions/1/lineage?direction=UPSTREAM&depth=2`);
    });
  });

  it('says when a graph was cut and when a version has no lineage', async () => {
    start(`/workspaces/${DEFAULT_WORKSPACE}/assets/${NORTH}/versions/1/lineage`, {
      [`GET ${API}/assets/${NORTH}`]: () => json(200, asset),
      [`GET ${API}/assets/${NORTH}/versions/1/lineage`]: () => json(200, { ...GRAPH, truncated: true, edges: [], nodes: [GRAPH.nodes[0]] }),
    });
    expect(await screen.findByText(/only the nearest 2,000 relationships are shown/)).toBeInTheDocument();
    expect(screen.getByText('No lineage is recorded for this version.')).toBeInTheDocument();
  });

  it('shows an error for a version that does not exist', async () => {
    start(`/workspaces/${DEFAULT_WORKSPACE}/assets/${NORTH}/versions/9/lineage`, {
      [`GET ${API}/assets/${NORTH}`]: () => json(200, asset),
      [`GET ${API}/assets/${NORTH}/versions/9/lineage`]: () => problem(404, 'ASSET_VERSION_NOT_FOUND'),
    });
    expect(await screen.findByRole('alert')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Back to version 9' })).toBeInTheDocument();
    expect(screen.queryByRole('heading', { name: /Lineage of/ })).not.toBeInTheDocument();
  });
});
