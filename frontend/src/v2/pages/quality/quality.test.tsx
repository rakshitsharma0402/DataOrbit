import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, describe, expect, it } from 'vitest';

import { ApiClient } from '../../api/client.ts';
import type { QualityReport, QualityRules, VersionProfile } from '../../api/types.ts';
import { expectNoAxeViolations } from '../../test/axe.ts';
import { DEFAULT_WORKSPACE, FakeSocket, fakeFetch, json, problem, session } from '../../test/fakes.ts';
import { V2App } from '../../V2App.tsx';

const API = `/api/v2/workspaces/${DEFAULT_WORKSPACE}`;
const ASSET = '55555555-5555-4555-8555-555555555555';
const ADA = '33333333-3333-4333-8333-333333333333';
const page = <T,>(items: T[]) => ({ items, page: { number: 0, size: 25, totalItems: items.length, totalPages: 1 } });

const asset = {
  assetId: ASSET, name: 'Stations', description: null, type: 'DATASET', ownerAccountId: ADA, tags: [], state: 'ACTIVE',
  availableVersions: 1, latestVersionNumber: 1, createdAt: '2026-12-12T10:00:00Z', updatedAt: '2026-12-12T10:00:00Z',
  deletedAt: null, etag: '"e"',
};
const version = {
  versionId: 'v-1', assetId: ASSET, versionNumber: 1, formatId: 'csv', formatOptions: {}, schemaId: null, sizeBytes: 10,
  sha256: 'a'.repeat(64), tier: 'HOT', policyId: 'p', policyRevision: 1, sourceJobId: null, state: 'AVAILABLE',
  createdAt: '2026-12-12T10:00:00Z', createdBy: ADA, deletedAt: null, deletedBy: null, purgeAfter: null, purgedAt: null,
};
const rules: QualityRules = {
  ruleSetId: 'rs-1', revision: 2, createdAt: '2026-12-12T10:00:00Z',
  rules: [
    { ruleId: 'r-1', type: 'NOT_NULL', column: 'station', severity: 'ERROR' },
    { ruleId: 'r-2', type: 'RANGE', column: 'celsius', min: -60, max: null, severity: 'WARNING' },
  ],
};

function start(path: string, routes: Parameters<typeof fakeFetch>[0]) {
  window.history.replaceState(null, '', path);
  const fake = fakeFetch({
    'GET /api/v2/session': () => json(200, session()),
    [`GET ${API}/members`]: () => json(200, page([])),
    [`GET ${API}/assets/${ASSET}`]: () => json(200, asset),
    [`GET ${API}/assets/${ASSET}/versions`]: () => json(200, page([version])),
    [`GET ${API}/assets/${ASSET}/versions/1`]: () => json(200, version),
    ...routes,
  });
  const view = render(<V2App api={new ApiClient(fake.fetch)} createSocket={FakeSocket.create} />);
  return { ...fake, ...view };
}

beforeEach(() => {
  FakeSocket.instances = [];
  window.localStorage.clear();
});

describe('quality rules on the asset page', () => {
  it('shows the rules as sentences and saves an edited revision', async () => {
    let saved: QualityRules = rules;
    const { calls, container } = start(`/workspaces/${DEFAULT_WORKSPACE}/assets/${ASSET}`, {
      [`GET ${API}/assets/${ASSET}/quality-rules`]: () => json(200, saved),
      [`PUT ${API}/assets/${ASSET}/quality-rules`]: (init) => {
        const body = JSON.parse(init.body as string) as { rules: QualityRules['rules'] };
        if (body.rules.some((rule) => rule.type === 'PATTERN' && rule.pattern === '(')) {
          return problem(400, 'INVALID_REQUEST', { fieldErrors: [{ field: '/rules/2/pattern', code: 'INVALID', message: 'bad' }] });
        }
        saved = { ...rules, revision: 3, rules: body.rules };
        return json(200, saved);
      },
    });

    expect(await screen.findByText('station has no empty values')).toBeInTheDocument();
    expect(screen.getByText('celsius is between -60 and any')).toBeInTheDocument();
    expect(screen.getByText('Revision 2')).toBeInTheDocument();
    await expectNoAxeViolations(container);

    fireEvent.click(screen.getByRole('button', { name: 'Edit rules' }));
    fireEvent.click(screen.getByRole('button', { name: 'Add rule' }));
    const third = within(screen.getByRole('group', { name: 'Rule 3' }));
    fireEvent.change(third.getByLabelText('Type'), { target: { value: 'PATTERN' } });
    fireEvent.change(third.getByLabelText('Column'), { target: { value: 'station' } });
    fireEvent.change(third.getByLabelText(/^Pattern/), { target: { value: '(' } });
    await expectNoAxeViolations(container);
    fireEvent.click(screen.getByRole('button', { name: 'Save rules' }));
    expect(await screen.findByText('Rule 3: pattern is not valid (INVALID).')).toBeInTheDocument();

    fireEvent.change(third.getByLabelText(/^Pattern/), { target: { value: '[A-Z]+' } });
    fireEvent.click(screen.getByRole('button', { name: 'Save rules' }));
    expect(await screen.findByText('Quality rules saved as revision 3.')).toBeInTheDocument();
    expect(screen.getByText('station matches [A-Z]+')).toBeInTheDocument();
    const put = calls.filter((call) => call.method === 'PUT').at(-1);
    expect(JSON.parse(put?.init.body as string)).toEqual({
      rules: [
        { type: 'NOT_NULL', column: 'station', severity: 'ERROR' },
        { type: 'RANGE', column: 'celsius', min: -60, max: null, severity: 'WARNING' },
        { type: 'PATTERN', column: 'station', pattern: '[A-Z]+', severity: 'ERROR' },
      ],
    });
  });

  it('shows rules read-only to a viewer', async () => {
    const finance = '22222222-2222-4222-8222-222222222222';
    const base = `/api/v2/workspaces/${finance}`;
    start(`/workspaces/${finance}/assets/${ASSET}`, {
      [`GET ${base}/members`]: () => json(200, page([])),
      [`GET ${base}/assets/${ASSET}`]: () => json(200, asset),
      [`GET ${base}/assets/${ASSET}/versions`]: () => json(200, page([])),
      [`GET ${base}/assets/${ASSET}/quality-rules`]: () => json(200, { ruleSetId: null, revision: 0, rules: [], createdAt: null }),
    });
    expect(await screen.findByText('No quality rules yet.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Edit rules' })).not.toBeInTheDocument();
  });
});

describe('quality on the version page', () => {
  const report: QualityReport = {
    reportId: 'q-1', versionId: 'v-1', ruleSetId: 'rs-1', ruleSetRevision: 2, jobId: null, outcome: 'FAILED',
    evaluatedAt: '2026-12-12T10:05:00Z',
    results: [
      { rule: rules.rules[0] ?? { type: 'NOT_NULL' }, status: 'FAILED', failingCount: 3, metrics: { checked: 10 }, failingLines: [2, 5, 9] },
      { rule: { ruleId: 'r-3', type: 'UNIQUE', column: 'id' }, status: 'ERROR', failingCount: 0, metrics: { reason: 'UNKNOWN_COLUMN' }, failingLines: [] },
    ],
  };
  const profile: VersionProfile = {
    versionId: 'v-1', rowCount: 1200, profiledAt: '2026-12-12T10:05:00Z',
    columns: [{ name: 'celsius', emptyCount: 4, numeric: true, minimum: '-12.5', maximum: '31' }],
  };

  it('shows the newest report and the profile', async () => {
    const { container } = start(`/workspaces/${DEFAULT_WORKSPACE}/assets/${ASSET}/versions/1`, {
      [`GET ${API}/assets/${ASSET}/versions/1/schema`]: () => problem(404, 'SCHEMA_NOT_FOUND'),
      [`GET ${API}/assets/${ASSET}/versions/1/quality-reports`]: () => json(200, { items: [report] }),
      [`GET ${API}/assets/${ASSET}/versions/1/profile`]: () => json(200, profile),
    });

    expect(await screen.findByText('2, 5, 9')).toBeInTheDocument();
    expect(screen.getByText(/Reason: UNKNOWN_COLUMN/)).toBeInTheDocument();
    expect(screen.getByText('Could not check')).toBeInTheDocument();
    expect(screen.getByText(/with rule revision 2/)).toBeInTheDocument();
    expect(await screen.findByText(`Rows: ${(1200).toLocaleString()}`)).toBeInTheDocument();
    expect(screen.getByRole('cell', { name: '-12.5' })).toBeInTheDocument();
    await expectNoAxeViolations(container);
  });

  it('says when a version has no report or profile', async () => {
    start(`/workspaces/${DEFAULT_WORKSPACE}/assets/${ASSET}/versions/1`, {
      [`GET ${API}/assets/${ASSET}/versions/1/quality-reports`]: () => json(200, { items: [] }),
      [`GET ${API}/assets/${ASSET}/versions/1/profile`]: () => problem(404, 'QUALITY_PROFILE_NOT_FOUND'),
    });
    expect(await screen.findByText('No quality report was recorded for this version.')).toBeInTheDocument();
    await waitFor(() => { expect(screen.getByText('No profile was recorded for this version.')).toBeInTheDocument(); });
  });
});
