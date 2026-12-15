import { fireEvent, render, screen, within } from '@testing-library/react';
import { beforeEach, describe, expect, it } from 'vitest';

import { ApiClient } from '../../api/client.ts';
import type { AuditRecord } from '../../api/types.ts';
import { expectNoAxeViolations } from '../../test/axe.ts';
import { DEFAULT_WORKSPACE, FINANCE_WORKSPACE, FakeSocket, fakeFetch, json, problem, session } from '../../test/fakes.ts';
import { V2App } from '../../V2App.tsx';
import { dayBoundary, detailsText } from './auditFormat.ts';

const ADA = '33333333-3333-4333-8333-333333333333';
const GRACE = '44444444-4444-4444-8444-444444444444';
const GONE = '99999999-9999-4999-8999-999999999999';
const API = `/api/v2/workspaces/${DEFAULT_WORKSPACE}`;
const page = <T,>(items: T[]) => ({ items, page: { number: 0, size: 50, totalItems: items.length, totalPages: 1 } });
const members = page([
  { accountId: ADA, username: 'ada', displayName: 'Ada Lovelace', role: 'ADMINISTRATOR', active: true },
  { accountId: GRACE, username: 'grace', displayName: 'Grace Hopper', role: 'MEMBER', active: true },
]);
const ACTIONS = { items: ['identity.membership.added', 'delivery.export.requested', 'catalog.asset-version.deletion-requested'] };

function record(sequence: number, overrides: Partial<AuditRecord> = {}): AuditRecord {
  return {
    sequence,
    eventId: `aaaaaaaa-aaaa-4aaa-8aaa-00000000000${String(sequence)}`,
    workspaceId: DEFAULT_WORKSPACE,
    actorType: 'ACCOUNT',
    actorAccountId: ADA,
    action: 'delivery.export.requested',
    resourceType: 'EXPORT',
    resourceId: 'bbbbbbbb-bbbb-4bbb-8bbb-000000000001',
    occurredAt: '2026-12-15T10:00:00Z',
    correlationId: 'cccccccc-cccc-4ccc-8ccc-000000000001',
    details: { destination: 'FILE' },
    ...overrides,
  };
}

function start(path: string, routes: Parameters<typeof fakeFetch>[0], signedIn = session()) {
  window.history.replaceState(null, '', path);
  const fake = fakeFetch({
    'GET /api/v2/session': () => json(200, signedIn),
    'GET /api/v2/audit-actions': () => json(200, ACTIONS),
    ...routes,
  });
  const view = render(<V2App api={new ApiClient(fake.fetch)} createSocket={FakeSocket.create} />);
  return { ...fake, ...view };
}

beforeEach(() => {
  FakeSocket.instances = [];
  window.localStorage.clear();
});

describe('the workspace audit log', () => {
  it('lists who did what, newest first, and filters by actor, action, resource and date', async () => {
    const { calls, container } = start(`/workspaces/${DEFAULT_WORKSPACE}/audit`, {
      [`GET ${API}/members`]: () => json(200, members),
      [`GET ${API}/audit-log`]: () => json(200, { ...page([
        record(3, { action: 'identity.membership.added', actorAccountId: GONE, resourceType: 'ACCOUNT',
          resourceId: GRACE, details: { role: 'MEMBER' } }),
        record(2, { actorType: 'SYSTEM', actorAccountId: null, action: 'catalog.asset-version.purged',
          resourceType: null, resourceId: null, details: {} }),
        record(1),
      ]), nextSequence: 3 }),
    });

    expect(await screen.findByRole('heading', { level: 1, name: 'Audit log' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Audit log' })).toHaveAttribute('aria-current', 'page');
    expect(await screen.findByText('Records found: 3')).toBeInTheDocument();
    const rows = within(screen.getByRole('table', { name: 'Audit log' })).getAllByRole('row');
    expect(rows[1]).toHaveTextContent('Member added');
    expect(rows[1]).toHaveTextContent(GONE);
    expect(rows[1]).toHaveTextContent('role: MEMBER');
    expect(rows[2]).toHaveTextContent('System');
    expect(rows[2]).toHaveTextContent('Version purged');
    expect(rows[3]).toHaveTextContent('Export requested');
    expect(await screen.findByRole('cell', { name: 'Ada Lovelace' })).toBeInTheDocument();
    expect(rows[3]).toHaveTextContent('EXPORT bbbbbbbb-bbbb-4bbb-8bbb-000000000001');
    await expectNoAxeViolations(container);

    fireEvent.change(screen.getByLabelText('Actor'), { target: { value: GRACE } });
    fireEvent.change(screen.getByLabelText('Action'), { target: { value: 'delivery.export.requested' } });
    fireEvent.change(screen.getByLabelText('Resource type'), { target: { value: ' EXPORT ' } });
    fireEvent.change(screen.getByLabelText(/^From/), { target: { value: '2026-12-14' } });
    fireEvent.change(screen.getByLabelText('To'), { target: { value: '2026-12-15' } });
    fireEvent.click(screen.getByRole('button', { name: 'Apply filters' }));
    await screen.findByRole('button', { name: 'Clear filters' });
    const query = new URLSearchParams(calls.filter((call) => call.path.endsWith('/audit-log')).at(-1)?.url.split('?')[1]);
    expect(query.get('actor')).toBe(GRACE);
    expect(query.get('action')).toBe('delivery.export.requested');
    expect(query.get('resourceType')).toBe('EXPORT');
    expect(query.get('from')).toBe(dayBoundary('2026-12-14', false));
    expect(query.get('to')).toBe(dayBoundary('2026-12-15', true));
    expect(query.get('resourceId')).toBeNull();

    fireEvent.click(screen.getByRole('button', { name: 'Clear filters' }));
    expect(screen.getByLabelText('Actor')).toHaveValue('');
  });

  it('is offered only to workspace administrators, and the server refuses others', async () => {
    start(`/workspaces/${FINANCE_WORKSPACE}/audit`, {
      [`GET /api/v2/workspaces/${FINANCE_WORKSPACE}/members`]: () => json(200, page([])),
      [`GET /api/v2/workspaces/${FINANCE_WORKSPACE}/audit-log`]: () => problem(403, 'FORBIDDEN'),
    });
    expect(await screen.findByText('This needs a role you do not have.', { exact: false })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Audit log' })).not.toBeInTheDocument();
  });
});

describe('the platform audit log', () => {
  it('shows sign-ins and accounts to platform administrators', async () => {
    const admin = session();
    admin.account.platformAdmin = true;
    const { calls, container } = start('/admin', {
      'GET /api/v2/accounts': () => json(200, page([{ accountId: ADA, username: 'ada', displayName: 'Ada Lovelace',
        platformAdmin: true, active: true, createdAt: '2026-12-12T10:00:00Z' }])),
      'GET /api/v2/workspaces': () => json(200, { items: admin.workspaces }),
      'GET /api/v2/audit-log': () => json(200, { ...page([
        record(2, { workspaceId: null, action: 'identity.login.failed', actorType: 'SYSTEM', actorAccountId: null,
          resourceType: null, resourceId: null, details: { knownAccount: false } }),
        record(1, { workspaceId: null, action: 'identity.login.succeeded', resourceType: 'ACCOUNT', resourceId: ADA,
          details: {} }),
      ]), nextSequence: 2 }),
    }, admin);

    fireEvent.click(await screen.findByRole('tab', { name: 'Platform audit log' }));
    expect(await screen.findByText('Failed sign-in')).toBeInTheDocument();
    expect(screen.getByText('knownAccount: false')).toBeInTheDocument();
    expect(await screen.findByRole('cell', { name: 'Ada Lovelace' })).toBeInTheDocument();
    expect(calls.some((call) => call.path === '/api/v2/audit-log')).toBe(true);
    await expectNoAxeViolations(container);
  });
});

describe('audit formatting', () => {
  it('writes details and day boundaries', () => {
    expect(detailsText(record(1, { details: { a: 1, b: null, c: { d: true } } }))).toBe('a: 1, b: null, c: {"d":true}');
    expect(detailsText(record(1, { details: {} }))).toBe('—');
    expect(dayBoundary('', false)).toBe('');
    expect(dayBoundary('nope', true)).toBe('');
    expect(new Date(dayBoundary('2026-12-15', true)).getTime() - new Date(dayBoundary('2026-12-15', false)).getTime())
      .toBe(24 * 3600 * 1000);
  });
});
