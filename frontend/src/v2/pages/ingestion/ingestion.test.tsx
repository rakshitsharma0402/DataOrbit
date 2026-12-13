import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, describe, expect, it } from 'vitest';

import { ApiClient } from '../../api/client.ts';
import type { IngestionRequest, Job, MaintenanceTask } from '../../api/types.ts';
import { expectNoAxeViolations } from '../../test/axe.ts';
import { DEFAULT_WORKSPACE, FINANCE_WORKSPACE, FakeSocket, fakeFetch, json, problem, session } from '../../test/fakes.ts';
import { V2App } from '../../V2App.tsx';
import { suggestDialect } from './ingestionFormat.ts';

const API = `/api/v2/workspaces/${DEFAULT_WORKSPACE}`;
const REQUEST = '99999999-9999-4999-8999-999999999999';
const ASSET = '55555555-5555-4555-8555-555555555555';
const JOB = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';
const TASK = 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb';

function request(overrides: Partial<IngestionRequest> = {}): IngestionRequest {
  return {
    requestId: REQUEST,
    connectorId: 'file-upload',
    assetId: ASSET,
    newAsset: true,
    targetAssetName: 'Stations',
    originalFilename: 'stations.csv',
    declaredSizeBytes: 2_000,
    formatId: 'csv',
    formatOptions: { delimiter: ';', comments: 'hash' },
    uploadState: 'STAGED',
    sizeBytes: 2_000,
    sha256: 'c'.repeat(64),
    disposition: 'NONE',
    jobId: JOB,
    jobState: 'RUNNING',
    resultVersionId: null,
    quarantineExpiresAt: null,
    issues: [],
    issuesTruncated: false,
    createdAt: '2026-12-12T10:00:00Z',
    updatedAt: '2026-12-12T10:01:00Z',
    ...overrides,
  };
}

function job(overrides: Partial<Job> = {}): Job {
  return {
    jobId: JOB,
    kind: 'INGESTION',
    subjectId: REQUEST,
    state: 'RUNNING',
    step: 'VALIDATING',
    attemptCount: 1,
    maxAttempts: 3,
    cancelRequested: false,
    failureCode: null,
    safeDiagnostic: null,
    nextAttemptAt: null,
    createdAt: '2026-12-12T10:00:00Z',
    createdBy: null,
    updatedAt: '2026-12-12T10:01:00Z',
    finishedAt: null,
    ...overrides,
  };
}

const page = <T,>(items: T[]) => ({ items, page: { number: 0, size: 25, totalItems: items.length, totalPages: 1 } });

function start(path: string, routes: Parameters<typeof fakeFetch>[0]) {
  window.history.replaceState(null, '', path);
  const fake = fakeFetch({
    'GET /api/v2/session': () => json(200, session()),
    [`GET ${API}/assets`]: () => json(200, page([])),
    ...routes,
  });
  const view = render(<V2App api={new ApiClient(fake.fetch)} createSocket={FakeSocket.create} />);
  return { ...fake, ...view };
}

function openSocket() {
  act(() => {
    FakeSocket.latest().open();
    FakeSocket.latest().receive({ type: 'subscribed', workspaceId: DEFAULT_WORKSPACE, topics: ['jobs', 'ingestion'] });
  });
}

beforeEach(() => {
  FakeSocket.instances = [];
  window.localStorage.clear();
});

describe('dialect suggestion', () => {
  it('finds the consistent delimiter and leading comment lines', () => {
    expect(suggestDialect('# exported\n# by station\nid;name\n1;a\n2;b')).toEqual({ delimiter: ';', comments: 'hash' });
    expect(suggestDialect('id|name|x\n1|a|b')).toEqual({ delimiter: '|', comments: 'none' });
    expect(suggestDialect('id\tname\n1\ta')).toEqual({ delimiter: 'tab', comments: 'none' });
    expect(suggestDialect('single column\nvalue')).toEqual({ delimiter: ',', comments: 'none' });
  });
});

describe('the ingestion list', () => {
  it('shows upload state, job state and result separately and filters by upload state', async () => {
    const { calls, container } = start(`/workspaces/${DEFAULT_WORKSPACE}/ingestion`, {
      [`GET ${API}/ingestion-requests`]: () =>
        json(200, page([request(), request({ requestId: ASSET, originalFilename: 'bad.csv', jobState: 'SUCCEEDED', disposition: 'QUARANTINED' })])),
    });

    const link = await screen.findByRole('link', { name: 'stations.csv' });
    expect(link).toHaveAttribute('href', `/workspaces/${DEFAULT_WORKSPACE}/ingestion/${REQUEST}`);
    expect(screen.getByRole('link', { name: 'Ingestion' })).toHaveAttribute('aria-current', 'page');
    expect(screen.getByRole('link', { name: 'Review' })).toBeInTheDocument();
    const table = within(screen.getByRole('table'));
    expect(table.getAllByText('Staged')).toHaveLength(2);
    expect(table.getByText('Running')).toBeInTheDocument();
    expect(table.getByText('Quarantined')).toBeInTheDocument();
    await expectNoAxeViolations(container);

    fireEvent.change(screen.getByLabelText('Upload'), { target: { value: 'RECOVERY_REQUIRED' } });
    await waitFor(() => {
      expect(calls.filter((call) => call.path === `${API}/ingestion-requests`).at(-1)?.url).toContain('uploadState=RECOVERY_REQUIRED');
    });
  });

  it('hides starting and review for a viewer', async () => {
    start(`/workspaces/${FINANCE_WORKSPACE}/ingestion`, {
      [`GET /api/v2/workspaces/${FINANCE_WORKSPACE}/ingestion-requests`]: () => json(200, page([])),
    });
    expect(await screen.findByText('Nothing ingested yet. Start a new ingestion to bring a file in.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'New ingestion' })).not.toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Review' })).not.toBeInTheDocument();
  });
});

describe('starting an ingestion', () => {
  it('suggests the CSV dialect, creates the request, sends the bytes and submits', async () => {
    const { calls, container } = start(`/workspaces/${DEFAULT_WORKSPACE}/ingestion/new`, {
      [`POST ${API}/ingestion-requests`]: () => json(201, request({ uploadState: 'INITIALIZED', jobId: null, jobState: null })),
      [`PUT ${API}/ingestion-requests/${REQUEST}/content`]: () => json(200, request({ jobId: null, jobState: null })),
      [`POST ${API}/ingestion-requests/${REQUEST}/submit`]: () => json(202, job({ state: 'QUEUED', step: null })),
      [`GET ${API}/ingestion-requests/${REQUEST}`]: () => json(200, request({ jobState: 'QUEUED' })),
      [`GET ${API}/jobs/${JOB}`]: () => json(200, job({ state: 'QUEUED', step: null })),
    });

    await screen.findByRole('heading', { name: 'New ingestion' });
    await expectNoAxeViolations(container);
    fireEvent.click(screen.getByRole('button', { name: 'Upload and ingest' }));
    expect(await screen.findByText('Choose a file to upload.')).toBeInTheDocument();

    const file = new File(['# exported\nstation;celsius\nA;1\nB;2\n'], 'stations.csv', { type: 'text/csv' });
    fireEvent.change(screen.getByLabelText('File'), { target: { files: [file] } });
    expect(await screen.findByText(/Suggested from the start of the file: Semicolon/)).toBeInTheDocument();
    expect(screen.getByLabelText('Delimiter')).toHaveValue(';');
    expect(screen.getByLabelText('Comment lines')).toHaveValue('hash');
    fireEvent.change(screen.getByLabelText(/New asset name/), { target: { value: 'Stations' } });
    fireEvent.click(screen.getByRole('button', { name: 'Upload and ingest' }));

    await screen.findByRole('heading', { name: 'Ingestion of stations.csv' });
    expect(window.location.pathname).toBe(`/workspaces/${DEFAULT_WORKSPACE}/ingestion/${REQUEST}`);
    const create = calls.find((call) => call.method === 'POST' && call.path === `${API}/ingestion-requests`);
    expect(JSON.parse(create?.init.body as string)).toEqual({
      connectorId: 'file-upload', targetAssetId: null, targetAssetName: 'Stations', originalFilename: 'stations.csv',
      declaredSizeBytes: file.size, formatId: 'csv', formatOptions: { delimiter: ';', comments: 'hash' },
    });
    const put = calls.find((call) => call.method === 'PUT');
    expect(new Headers(put?.init.headers).get('Content-Type')).toBe('application/octet-stream');
    expect(calls.some((call) => call.path.endsWith('/submit'))).toBe(true);
  });

  it('checks the status after a lost upload response and submits what was staged, never sending twice', async () => {
    const { calls } = start(`/workspaces/${DEFAULT_WORKSPACE}/ingestion/new`, {
      [`POST ${API}/ingestion-requests`]: () => json(201, request({ uploadState: 'INITIALIZED', jobId: null, jobState: null })),
      [`PUT ${API}/ingestion-requests/${REQUEST}/content`]: () => { throw new TypeError('connection reset'); },
      [`GET ${API}/ingestion-requests/${REQUEST}`]: () => json(200, request({ jobId: null, jobState: null })),
      [`POST ${API}/ingestion-requests/${REQUEST}/submit`]: () => json(202, job({ state: 'QUEUED', step: null })),
      [`GET ${API}/jobs/${JOB}`]: () => json(200, job({ state: 'QUEUED', step: null })),
    });

    await screen.findByRole('heading', { name: 'New ingestion' });
    fireEvent.change(screen.getByLabelText('File'), { target: { files: [new File(['{"a":1}\n'], 'events.jsonl')] } });
    expect(screen.getByLabelText('Format')).toHaveValue('jsonl');
    fireEvent.click(screen.getByRole('button', { name: 'Upload and ingest' }));

    await screen.findByRole('heading', { name: 'Ingestion of stations.csv' });
    expect(calls.filter((call) => call.method === 'PUT')).toHaveLength(1);
    expect(calls.filter((call) => call.path.endsWith('/submit'))).toHaveLength(1);
  });

  it('chooses an existing asset as the target', async () => {
    const { calls } = start(`/workspaces/${DEFAULT_WORKSPACE}/ingestion/new`, {
      [`GET ${API}/assets`]: () => json(200, page([{ assetId: ASSET, name: 'Orders 2026' }])),
      [`POST ${API}/ingestion-requests`]: () => problem(409, 'ASSET_NOT_FOUND'),
    });
    await screen.findByRole('heading', { name: 'New ingestion' });
    fireEvent.change(screen.getByLabelText('Ingest into'), { target: { value: 'existing' } });
    fireEvent.change(screen.getByLabelText('File'), { target: { files: [new File(['x'], 'data.parquet')] } });
    fireEvent.click(screen.getByRole('button', { name: 'Upload and ingest' }));
    expect(await screen.findByText('Choose an asset', { selector: '.do-field__error' })).toBeInTheDocument();
    await screen.findByRole('option', { name: 'Orders 2026' });
    fireEvent.change(screen.getByLabelText('Existing asset'), { target: { value: ASSET } });
    fireEvent.click(screen.getByRole('button', { name: 'Upload and ingest' }));
    expect(await screen.findByText('The asset does not exist or was deleted.')).toBeInTheDocument();
    const create = calls.find((call) => call.method === 'POST');
    expect(JSON.parse(create?.init.body as string)).toMatchObject({ targetAssetId: ASSET, targetAssetName: null, formatId: 'parquet', formatOptions: {} });
  });
});

describe('an ingestion request', () => {
  it('shows the live step with measured progress only', async () => {
    const { container } = start(`/workspaces/${DEFAULT_WORKSPACE}/ingestion/${REQUEST}`, {
      [`GET ${API}/ingestion-requests/${REQUEST}`]: () => json(200, request()),
      [`GET ${API}/jobs/${JOB}`]: () => json(200, job()),
    });

    await screen.findByRole('heading', { name: 'Ingestion of stations.csv' });
    expect(await screen.findByText('Validating')).toBeInTheDocument();
    expect(screen.getByText('This step reports no measured progress.')).toBeInTheDocument();
    expect(screen.queryByRole('progressbar')).not.toBeInTheDocument();
    await expectNoAxeViolations(container);

    openSocket();
    act(() => {
      FakeSocket.latest().receive({ type: 'progress', workspaceId: DEFAULT_WORKSPACE, jobId: JOB, step: 'EVALUATING_QUALITY', percent: 40 });
    });
    expect(await screen.findByText('Progress of Checking quality: 40%')).toBeInTheDocument();
    expect(screen.getByRole('progressbar')).toHaveAttribute('value', '40');
    act(() => {
      FakeSocket.latest().receive({ type: 'progress', workspaceId: DEFAULT_WORKSPACE, jobId: 'other', step: 'STORING', percent: 90 });
    });
    expect(screen.getByRole('progressbar')).toHaveAttribute('value', '40');
  });

  it('shows content problems and the quarantine end of an invalid file as a completed job', async () => {
    start(`/workspaces/${DEFAULT_WORKSPACE}/ingestion/${REQUEST}`, {
      [`GET ${API}/ingestion-requests/${REQUEST}`]: () => json(200, request({
        jobState: 'SUCCEEDED', disposition: 'QUARANTINED', quarantineExpiresAt: '2026-12-19T10:00:00Z', issuesTruncated: true,
        issues: [{ code: 'FIELD_COUNT', severity: 'ERROR', message: 'Expected 2 fields, found 3.', lineNumber: 4 }],
      })),
      [`GET ${API}/jobs/${JOB}`]: () => json(200, job({ state: 'SUCCEEDED', step: 'QUARANTINING' })),
    });
    expect(await screen.findByText('Line 4: Expected 2 fields, found 3.')).toBeInTheDocument();
    expect(screen.getByText('More problems were found than are shown.')).toBeInTheDocument();
    expect(screen.getByText(new RegExp(`quarantined until ${new Date('2026-12-19T10:00:00Z').toLocaleString().replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}`))).toBeInTheDocument();
  });

  it('links a registered request to its version and quality report', async () => {
    start(`/workspaces/${DEFAULT_WORKSPACE}/ingestion/${REQUEST}`, {
      [`GET ${API}/ingestion-requests/${REQUEST}`]: () => json(200, request({ jobState: 'SUCCEEDED', disposition: 'REGISTERED', resultVersionId: 'v-2' })),
      [`GET ${API}/jobs/${JOB}`]: () => json(200, job({ state: 'SUCCEEDED', step: 'STORING' })),
      [`GET ${API}/assets/${ASSET}/versions`]: () => json(200, page([{ versionId: 'v-2', versionNumber: 2 }])),
    });
    expect(await screen.findByRole('link', { name: 'Open version 2 and its quality report' }))
      .toHaveAttribute('href', `/workspaces/${DEFAULT_WORKSPACE}/assets/${ASSET}/versions/2`);
  });

  it('lets an administrator discard an upload that needs review, after confirmation', async () => {
    let discarded = false;
    const { calls } = start(`/workspaces/${DEFAULT_WORKSPACE}/ingestion/${REQUEST}`, {
      [`GET ${API}/ingestion-requests/${REQUEST}`]: () =>
        json(200, request(discarded ? { uploadState: 'INITIALIZED', jobId: null, jobState: null }
          : { uploadState: 'RECOVERY_REQUIRED', jobId: null, jobState: null })),
      [`POST ${API}/ingestion-requests/${REQUEST}/review`]: () => {
        discarded = true;
        return json(200, request({ uploadState: 'INITIALIZED', jobId: null, jobState: null }));
      },
    });
    expect(await screen.findByText(/needs a review by a workspace administrator/)).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Discard staged upload' }));
    const dialog = screen.getByRole('dialog', { name: 'Discard staged upload' });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Discard staged upload' }));
    expect(await screen.findByText('The staged upload was discarded.')).toBeInTheDocument();
    const review = calls.find((call) => call.path.endsWith('/review'));
    expect(JSON.parse(review?.init.body as string)).toEqual({ action: 'DISCARD_UPLOAD' });
    expect(await screen.findByRole('heading', { name: 'Send the file' })).toBeInTheDocument();
  });
});

describe('the review queue', () => {
  const task: MaintenanceTask = {
    taskId: TASK, type: 'STAGING_CLEANUP', subjectId: REQUEST, state: 'BLOCKED', dueAt: '2026-12-12T09:00:00Z',
    attemptCount: 1, lastError: 'STAGED_OBJECT_CHANGED', updatedAt: '2026-12-12T09:00:00Z',
  };

  it('lists jobs, uploads and blocked tasks and runs confirmed actions', async () => {
    let retried = false;
    const { calls, container } = start(`/workspaces/${DEFAULT_WORKSPACE}/review`, {
      [`GET ${API}/jobs`]: () => json(200, page(retried ? [] : [job({ state: 'RECOVERY_REQUIRED', failureCode: 'JOB_OUTPUT_UNPROVEN' })])),
      [`GET ${API}/ingestion-requests`]: () => json(200, page([request({ uploadState: 'RECOVERY_REQUIRED', originalFilename: 'lost.csv' })])),
      [`GET ${API}/maintenance-tasks`]: () => json(200, page([task])),
      [`POST ${API}/jobs/${JOB}/review`]: () => { retried = true; return json(200, job({ state: 'QUEUED' })); },
      [`POST ${API}/maintenance-tasks/${TASK}/review`]: () => problem(409, 'TASK_NOT_REVIEWABLE'),
    });

    expect(await screen.findByText('JOB_OUTPUT_UNPROVEN')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'lost.csv' })).toBeInTheDocument();
    expect(screen.getByText('Staging cleanup')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Review' })).toHaveAttribute('aria-current', 'page');
    await expectNoAxeViolations(container);
    expect(calls.find((call) => call.path === `${API}/jobs`)?.url).toContain('state=RECOVERY_REQUIRED');
    expect(calls.find((call) => call.path === `${API}/maintenance-tasks`)?.url).toContain('state=BLOCKED');

    fireEvent.click(screen.getByRole('button', { name: 'Retry job' }));
    fireEvent.click(within(screen.getByRole('dialog', { name: 'Retry job' })).getByRole('button', { name: 'Retry job' }));
    expect(await screen.findByText('The job was reviewed: Queued.')).toBeInTheDocument();
    expect(JSON.parse(calls.find((call) => call.path.endsWith(`/jobs/${JOB}/review`))?.init.body as string)).toEqual({ action: 'RETRY' });
    expect(await screen.findByText('No jobs need review.')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Close task' }));
    fireEvent.click(within(screen.getByRole('dialog', { name: 'Close task' })).getByRole('button', { name: 'Close task' }));
    expect(await screen.findByText('The maintenance task is no longer blocked.')).toBeInTheDocument();
  });

  it('is only for workspace administrators', async () => {
    start(`/workspaces/${FINANCE_WORKSPACE}/review`, {});
    expect(await screen.findByText('Only workspace administrators can review.')).toBeInTheDocument();
  });
});
