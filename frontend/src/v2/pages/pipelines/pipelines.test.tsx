import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, describe, expect, it } from 'vitest';

import { ApiClient } from '../../api/client.ts';
import type { Graph, Pipeline, PipelineRun, PipelineSchedule, PipelineVersion, RunStep } from '../../api/types.ts';
import { expectNoAxeViolations } from '../../test/axe.ts';
import { DEFAULT_WORKSPACE, FINANCE_WORKSPACE, FakeSocket, fakeFetch, json, problem, session } from '../../test/fakes.ts';
import { V2App } from '../../V2App.tsx';
import { layout } from './graphLayout.ts';

const API = `/api/v2/workspaces/${DEFAULT_WORKSPACE}/pipelines`;
const PIPELINE = '77777777-7777-4777-8777-777777777777';
const RUN = '88888888-8888-4888-8888-888888888888';
const SCHEDULE = '66666666-6666-4666-8666-666666666666';
const ASSET = '55555555-5555-4555-8555-555555555555';

const GRAPH: Graph = {
  inputs: [{ alias: 'orders', asset: 'Orders', version: null }, { alias: 'regions', asset: 'Regions', version: 3 }],
  outputs: [{ alias: 'daily', asset: 'Daily orders', format: 'parquet' }],
  nodes: [
    { id: 'recent', type: 'sql', summary: 'SELECT from orders', output: null },
    { id: 'joined', type: 'transform', summary: 'join with regions', output: null },
    { id: 'checked', type: 'quality', summary: '1 rule', output: null },
    { id: 'write_daily', type: 'write', summary: 'write daily', output: 'daily' },
  ],
  edges: [
    { from: 'orders', to: 'recent', data: true },
    { from: 'recent', to: 'joined', data: true },
    { from: 'regions', to: 'joined', data: true },
    { from: 'joined', to: 'checked', data: true },
    { from: 'checked', to: 'write_daily', data: true },
    { from: 'recent', to: 'write_daily', data: false },
  ],
  plan: ['recent', 'joined', 'checked', 'write_daily'],
};

const SOURCE = 'name: daily-orders\nschemaVersion: 1\n';

function pipeline(overrides: Partial<Pipeline> = {}): Pipeline {
  return {
    pipelineId: PIPELINE, name: 'daily-orders', description: 'Orders per day', activeVersionId: 'v1', activeVersionNumber: 1,
    latestVersionNumber: 2, createdAt: '2026-12-14T08:00:00Z', updatedAt: '2026-12-14T08:00:00Z', ...overrides,
  };
}

function version(overrides: Partial<PipelineVersion> = {}): PipelineVersion {
  return {
    versionId: 'v1', pipelineId: PIPELINE, versionNumber: 1, sourceFormat: 'YAML', source: SOURCE, canonical: '{}',
    schemaVersion: 1, sha256: 'a'.repeat(64), validationState: 'VALID', validationErrors: [], graph: GRAPH, active: true,
    createdBy: null, createdAt: '2026-12-14T08:00:00Z', ...overrides,
  };
}

const DRAFT = version({
  versionId: 'v2', versionNumber: 2, active: false, validationState: 'INVALID', graph: null,
  validationErrors: [{ field: '/nodes/0/query', code: 'SQL_INVALID', message: 'The query does not parse.' }],
});

function schedule(overrides: Partial<PipelineSchedule> = {}): PipelineSchedule {
  return {
    scheduleId: SCHEDULE, type: 'CRON', cron: '0 6 * * *', timeZone: 'Asia/Kolkata', at: null, parameters: { since: '2026-01-01' },
    state: 'ACTIVE', nextFireAt: '2026-12-15T00:30:00Z', lastFiredAt: null, lastOutcome: null, lastRunId: null,
    lastFailureCode: null, ...overrides,
  };
}

function step(overrides: Partial<RunStep> = {}): RunStep {
  return {
    nodeId: 'recent', type: 'sql', position: 1, state: 'SUCCEEDED', attempts: 1, startedAt: '2026-12-14T09:00:00Z',
    finishedAt: '2026-12-14T09:00:01.500Z', rowCount: 1200, outputAlias: null, outputAssetId: null, outputVersionId: null,
    qualityOutcome: null, qualityRules: [], failureCode: null, safeDiagnostic: null, ...overrides,
  };
}

function run(overrides: Partial<PipelineRun> = {}): PipelineRun {
  return {
    runId: RUN, pipelineId: PIPELINE, pipelineVersionId: 'v1', versionNumber: 1, state: 'RUNNING', step: 'joined',
    trigger: 'MANUAL', scheduleId: null, parameters: { since: '2026-01-01' }, inputVersions: { orders: 'ov-9' },
    failureCode: null, safeDiagnostic: null, createdBy: null, createdAt: '2026-12-14T09:00:00Z',
    updatedAt: '2026-12-14T09:00:02Z', finishedAt: null,
    steps: [
      step(),
      step({ nodeId: 'joined', type: 'transform', position: 2, state: 'RUNNING', finishedAt: null, rowCount: null }),
      step({ nodeId: 'write_daily', type: 'write', position: 4, state: 'PENDING', startedAt: null, finishedAt: null, rowCount: null, outputAlias: 'daily' }),
    ],
    ...overrides,
  };
}

function runStatus(): HTMLElement {
  const element = document.querySelector<HTMLElement>('.do-run-status');
  if (element === null) {
    throw new Error('no run status');
  }
  return element;
}

const page = <T,>(items: T[]) => ({ items, page: { number: 0, size: 25, totalItems: items.length, totalPages: 1 } });

function start(path: string, routes: Parameters<typeof fakeFetch>[0]) {
  window.history.replaceState(null, '', path);
  const fake = fakeFetch({ 'GET /api/v2/session': () => json(200, session()), ...routes });
  const view = render(<V2App api={new ApiClient(fake.fetch)} createSocket={FakeSocket.create} />);
  return { ...fake, ...view };
}

function openSocket() {
  act(() => {
    FakeSocket.latest().open();
    FakeSocket.latest().receive({ type: 'subscribed', workspaceId: DEFAULT_WORKSPACE, topics: ['jobs', 'pipelines'] });
  });
}

function event(type: string) {
  return {
    type: 'event',
    event: {
      eventId: crypto.randomUUID(), type, sequence: 1, occurredAt: '2026-12-14T09:00:03Z', workspaceId: DEFAULT_WORKSPACE,
      correlationId: 'c', subject: { type: 'pipeline-run', id: RUN }, data: {},
    },
  };
}

const pipelineRoutes = {
  [`GET ${API}/${PIPELINE}`]: () => json(200, pipeline()),
  [`GET ${API}/${PIPELINE}/versions`]: () => json(200, page([version(), DRAFT])),
  [`GET ${API}/${PIPELINE}/schedules`]: () => json(200, { items: [schedule()] }),
  [`GET ${API}/${PIPELINE}/runs`]: () => json(200, page([run({ steps: [] })])),
};

beforeEach(() => {
  FakeSocket.instances = [];
  window.localStorage.clear();
});

describe('the graph layout', () => {
  it('puts inputs first, each node after what it reads or waits for, and outputs last', () => {
    const { boxes, lines, columns } = layout(GRAPH);
    const column = (key: string) => boxes.find((box) => box.key === key)?.column;
    expect(column('input:orders')).toBe(0);
    expect(column('input:regions')).toBe(0);
    expect(column('node:recent')).toBe(1);
    expect(column('node:joined')).toBe(2);
    expect(column('node:checked')).toBe(3);
    expect(column('node:write_daily')).toBe(4);
    expect(column('output:daily')).toBe(5);
    expect(columns).toBe(6);
    expect(lines).toContainEqual({ from: 'node:write_daily', to: 'output:daily', data: true });
    expect(lines).toContainEqual({ from: 'node:recent', to: 'node:write_daily', data: false });
  });
});

describe('the pipeline list', () => {
  it('shows name, active version, schedule and last run state', async () => {
    const { container } = start(`/workspaces/${DEFAULT_WORKSPACE}/pipelines`, {
      [`GET ${API}`]: () => json(200, page([pipeline(), pipeline({ pipelineId: ASSET, name: 'drafty', activeVersionNumber: null })])),
      [`GET ${API}/${PIPELINE}/schedules`]: () => json(200, { items: [schedule()] }),
      [`GET ${API}/${PIPELINE}/runs`]: () => json(200, page([run({ state: 'SUCCEEDED', steps: [] })])),
      [`GET ${API}/${ASSET}/schedules`]: () => json(200, { items: [] }),
      [`GET ${API}/${ASSET}/runs`]: () => json(200, page([])),
    });

    const link = await screen.findByRole('link', { name: 'daily-orders' });
    expect(link).toHaveAttribute('href', `/workspaces/${DEFAULT_WORKSPACE}/pipelines/${PIPELINE}`);
    expect(screen.getByRole('link', { name: 'Pipelines' })).toHaveAttribute('aria-current', 'page');
    const table = within(screen.getByRole('table'));
    expect(table.getByText('Version 1')).toBeInTheDocument();
    expect(table.getByText('Drafts only')).toBeInTheDocument();
    expect(await table.findByText(/Cron 0 6 \* \* \* \(Asia\/Kolkata\)/)).toBeInTheDocument();
    expect(table.getByText('Succeeded')).toBeInTheDocument();
    expect(table.getByText('No runs yet')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'New pipeline' })).toBeInTheDocument();
    await expectNoAxeViolations(container);
  });

  it('hides creating for a viewer', async () => {
    start(`/workspaces/${FINANCE_WORKSPACE}/pipelines`, {
      [`GET /api/v2/workspaces/${FINANCE_WORKSPACE}/pipelines`]: () => json(200, page([])),
    });
    expect(await screen.findByText('No pipelines yet. Create one from a YAML or JSON definition.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'New pipeline' })).not.toBeInTheDocument();
  });
});

describe('the pipeline page', () => {
  it('draws the graph of the stored definition with a text alternative and shows the source', async () => {
    const { container } = start(`/workspaces/${DEFAULT_WORKSPACE}/pipelines/${PIPELINE}`, pipelineRoutes);

    await screen.findByRole('heading', { name: 'daily-orders' });
    expect(screen.getByRole('img', { name: 'Pipeline graph' })).toBeInTheDocument();
    const text = within(container.querySelector<HTMLElement>('.do-graph__text') ?? container);
    expect(text.getByText('Input orders: asset Orders, latest version.')).toBeInTheDocument();
    expect(text.getByText(/Node joined \(transform\): join with regions\. Reads recent, regions\./)).toBeInTheDocument();
    expect(text.getByText(/Node write_daily \(write\): write daily\. Reads checked\. Waits for recent\. Writes output daily\./)).toBeInTheDocument();
    expect(text.getByText('Output daily: asset Daily orders as parquet.')).toBeInTheDocument();
    expect(container.querySelector('pre code')?.textContent).toBe(SOURCE);
    await expectNoAxeViolations(container);
  });

  it('shows the validation results of an invalid draft and activates a valid version after confirmation', async () => {
    const { calls } = start(`/workspaces/${DEFAULT_WORKSPACE}/pipelines/${PIPELINE}`, {
      ...pipelineRoutes,
      [`GET ${API}/${PIPELINE}/versions`]: () => json(200, page([version({ active: false }), DRAFT])),
      [`GET ${API}/${PIPELINE}`]: () => json(200, pipeline({ activeVersionNumber: null })),
      [`POST ${API}/${PIPELINE}/versions/1/activate`]: () => json(200, version()),
    });

    await screen.findByRole('heading', { name: 'daily-orders' });
    expect(screen.getByText('Invalid')).toBeInTheDocument();
    expect(screen.getByText('/nodes/0/query')).toBeInTheDocument();
    expect(screen.getByText(/The query does not parse\./)).toBeInTheDocument();
    expect(screen.getByText('An invalid version has no graph.')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('tab', { name: 'Versions' }));
    expect(screen.queryByRole('button', { name: 'Activate version 2' })).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Activate version 1' }));
    const dialog = within(await screen.findByRole('dialog'));
    expect(dialog.getByText(/its schedules replace the current ones/)).toBeInTheDocument();
    fireEvent.click(dialog.getByRole('button', { name: 'Activate' }));
    await waitFor(() => {
      expect(calls.some((call) => call.method === 'POST' && call.path.endsWith('/versions/1/activate'))).toBe(true);
    });
  });

  it('lists schedules and runs, and starts a run with parameter values', async () => {
    const { calls } = start(`/workspaces/${DEFAULT_WORKSPACE}/pipelines/${PIPELINE}`, {
      ...pipelineRoutes,
      [`POST ${API}/${PIPELINE}/runs`]: () => json(202, run({ state: 'QUEUED', steps: [] })),
      [`GET ${API}/${PIPELINE}/runs/${RUN}`]: () => json(200, run({ state: 'QUEUED', steps: [] })),
    });

    await screen.findByRole('heading', { name: 'daily-orders' });
    fireEvent.click(screen.getByRole('tab', { name: 'Schedules' }));
    expect(screen.getByText(/Cron 0 6 \* \* \* \(Asia\/Kolkata\)/)).toBeInTheDocument();
    expect(screen.getByText('since = "2026-01-01"')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('tab', { name: 'Runs' }));
    expect(within(screen.getByRole('table')).getByText('Running')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Run now' }));
    const dialog = within(await screen.findByRole('dialog'));
    fireEvent.change(dialog.getByLabelText(/Parameters/), { target: { value: '[1]' } });
    fireEvent.click(dialog.getByRole('button', { name: 'Start run' }));
    expect(await dialog.findByText('Enter one JSON object, such as {}.')).toBeInTheDocument();
    fireEvent.change(dialog.getByLabelText(/Parameters/), { target: { value: '{"since": "2026-02-01"}' } });
    fireEvent.click(dialog.getByRole('button', { name: 'Start run' }));

    await waitFor(() => { expect(window.location.pathname).toBe(`/workspaces/${DEFAULT_WORKSPACE}/pipelines/${PIPELINE}/runs/${RUN}`); });
    const post = calls.find((call) => call.method === 'POST' && call.path === `${API}/${PIPELINE}/runs`);
    expect(JSON.parse(post?.init.body as string)).toEqual({ versionNumber: 1, parameters: { since: '2026-02-01' } });
  });
});

describe('a new pipeline', () => {
  it('shows the server\'s problems for a definition and creates a valid one', async () => {
    let created = false;
    const { calls, container } = start(`/workspaces/${DEFAULT_WORKSPACE}/pipelines/new`, {
      [`POST ${API}/validate`]: () => json(200, {
        valid: false, name: 'daily-orders', sha256: null, graph: null,
        errors: [{ field: '/inputs/orders/asset', code: 'ASSET_UNKNOWN', message: 'No asset named Orders.' }],
      }),
      [`POST ${API}`]: () => {
        created = true;
        return json(201, version());
      },
      ...pipelineRoutes,
    });

    await screen.findByRole('heading', { name: 'New pipeline' });
    await expectNoAxeViolations(container);
    expect(screen.getByRole('button', { name: 'Check' })).toBeDisabled();
    fireEvent.change(screen.getByLabelText(/^Definition/), { target: { value: SOURCE } });
    fireEvent.click(screen.getByRole('button', { name: 'Check' }));
    expect(await screen.findByText('/inputs/orders/asset')).toBeInTheDocument();
    expect(screen.getByText(/No asset named Orders\./)).toBeInTheDocument();
    expect(screen.getByLabelText(/^Definition/)).toHaveAttribute('aria-invalid', 'true');

    fireEvent.change(screen.getByLabelText('Format'), { target: { value: 'JSON' } });
    fireEvent.click(screen.getByRole('button', { name: 'Create pipeline' }));
    await screen.findByRole('heading', { name: 'daily-orders' });
    expect(created).toBe(true);
    const post = calls.find((call) => call.method === 'POST' && call.path === API);
    expect(JSON.parse(post?.init.body as string)).toEqual({ format: 'JSON', definition: SOURCE, draft: false });
  });

  it('lists the field errors of a rejected definition', async () => {
    start(`/workspaces/${DEFAULT_WORKSPACE}/pipelines/new`, {
      [`POST ${API}`]: () => problem(422, 'PIPELINE_DEFINITION_INVALID', {
        fieldErrors: [{ field: '/nodes/1/operation', code: 'NODE_UNKNOWN', message: 'Unknown input node.' }],
      }),
    });
    await screen.findByRole('heading', { name: 'New pipeline' });
    fireEvent.change(screen.getByLabelText(/^Definition/), { target: { value: SOURCE } });
    fireEvent.click(screen.getByRole('button', { name: 'Save as draft' }));
    expect(await screen.findByText('The definition has problems. Fix them and try again.')).toBeInTheDocument();
    expect(screen.getByText('/nodes/1/operation')).toBeInTheDocument();
  });
});

describe('the run detail', () => {
  it('shows steps with states, attempts, timings and outputs, and updates live', async () => {
    let current = run();
    const { container } = start(`/workspaces/${DEFAULT_WORKSPACE}/pipelines/${PIPELINE}/runs/${RUN}`, {
      [`GET ${API}/${PIPELINE}`]: () => json(200, pipeline()),
      [`GET ${API}/${PIPELINE}/runs/${RUN}`]: () => json(200, current),
    });
    await screen.findByRole('heading', { name: /Run of daily-orders/ });
    openSocket();
    expect(runStatus()).toHaveTextContent('State: Running');
    expect(runStatus()).toHaveTextContent('Current node: joined');
    const table = within(screen.getByRole('table'));
    expect(table.getByText('1.5 s')).toBeInTheDocument();
    expect(table.getByText('1,200')).toBeInTheDocument();
    expect(table.getByText('Output daily (registered when the run succeeds)')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Cancel run' })).toBeInTheDocument();
    await expectNoAxeViolations(container);

    act(() => {
      FakeSocket.latest().receive({ type: 'progress', workspaceId: DEFAULT_WORKSPACE, jobId: RUN, step: 'checked' });
    });
    expect(await screen.findByText(/Current node: checked/)).toBeInTheDocument();

    current = run({
      state: 'SUCCEEDED', step: null, finishedAt: '2026-12-14T09:00:05Z',
      steps: [
        step(),
        step({ nodeId: 'joined', type: 'transform', position: 2 }),
        step({
          nodeId: 'checked', type: 'quality', position: 3, qualityOutcome: 'PASSED',
          qualityRules: [{ rule: 'notNull', column: 'region', status: 'PASSED', failingCount: 0, failingLines: [] }],
        }),
        step({ nodeId: 'write_daily', type: 'write', position: 4, outputAlias: 'daily', outputAssetId: ASSET, outputVersionId: 'ov' }),
      ],
    });
    act(() => {
      FakeSocket.latest().receive(event('pipelines.run.succeeded'));
    });
    await waitFor(() => { expect(runStatus()).toHaveTextContent('State: Succeeded'); });
    expect(screen.queryByText(/Current node/)).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Output daily' })).toHaveAttribute('href', `/workspaces/${DEFAULT_WORKSPACE}/assets/${ASSET}`);
    expect(screen.getByText('notNull (region): PASSED, 0 failing')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Cancel run' })).not.toBeInTheDocument();
  });

  it('names each input version by its asset and version number once the run\'s lineage has it', async () => {
    start(`/workspaces/${DEFAULT_WORKSPACE}/pipelines/${PIPELINE}/runs/${RUN}`, {
      [`GET ${API}/${PIPELINE}`]: () => json(200, pipeline()),
      [`GET ${API}/${PIPELINE}/runs/${RUN}`]: () => json(200, run({ state: 'SUCCEEDED', step: null, steps: [] })),
      [`GET /api/v2/workspaces/${DEFAULT_WORKSPACE}/jobs/${RUN}/lineage`]: () => json(200, {
        jobId: RUN,
        nodes: [{ versionId: 'ov-9', assetId: ASSET, assetName: 'orders', versionNumber: 3, formatId: 'csv', state: 'AVAILABLE', createdAt: '2026-12-14T08:00:00Z' }],
        edges: [],
      }),
    });
    const link = await screen.findByRole('link', { name: 'orders, version 3' });
    expect(link).toHaveAttribute('href', `/workspaces/${DEFAULT_WORKSPACE}/assets/${ASSET}/versions/3`);
  });

  it('shows an input\'s version ID while the run\'s lineage does not name it', async () => {
    start(`/workspaces/${DEFAULT_WORKSPACE}/pipelines/${PIPELINE}/runs/${RUN}`, {
      [`GET ${API}/${PIPELINE}`]: () => json(200, pipeline()),
      [`GET ${API}/${PIPELINE}/runs/${RUN}`]: () => json(200, run()),
    });
    await screen.findByRole('heading', { name: /Run of daily-orders/ });
    expect(screen.getByText('ov-9')).toBeInTheDocument();
  });

  it('shows a failed step\'s code and safe diagnostic', async () => {
    start(`/workspaces/${DEFAULT_WORKSPACE}/pipelines/${PIPELINE}/runs/${RUN}`, {
      [`GET ${API}/${PIPELINE}`]: () => json(200, pipeline()),
      [`GET ${API}/${PIPELINE}/runs/${RUN}`]: () => json(200, run({
        state: 'FAILED', step: null, failureCode: 'NODE_TIMED_OUT', safeDiagnostic: 'Node joined ran longer than 60 s.',
        finishedAt: '2026-12-14T09:01:05Z',
        steps: [step({ nodeId: 'joined', state: 'FAILED', attempts: 2, failureCode: 'NODE_TIMED_OUT', safeDiagnostic: 'Timed out.' })],
      })),
    });
    await screen.findByRole('heading', { name: /Run of daily-orders/ });
    expect(screen.getAllByText('NODE_TIMED_OUT')).toHaveLength(2);
    expect(screen.getByText(/Node joined ran longer than 60 s\./)).toBeInTheDocument();
    expect(within(screen.getByRole('table')).getByText('2')).toBeInTheDocument();
  });
});
