import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, describe, expect, it } from 'vitest';

import { ApiClient } from './api/client.ts';
import type { Member } from './api/types.ts';
import { expectNoAxeViolations } from './test/axe.ts';
import { DEFAULT_WORKSPACE, FINANCE_WORKSPACE, FakeSocket, fakeFetch, json, problem, session } from './test/fakes.ts';
import { V2App } from './V2App.tsx';

const members: Member[] = [
  { accountId: '33333333-3333-4333-8333-333333333333', username: 'ada', displayName: 'Ada Lovelace', role: 'ADMINISTRATOR', active: true },
  { accountId: '44444444-4444-4444-8444-444444444444', username: 'grace', displayName: 'Grace Hopper', role: 'VIEWER', active: true },
];
const membersPage = { items: members, page: { number: 0, size: 50, totalItems: 2, totalPages: 1 } };

function start(path: string, routes: Parameters<typeof fakeFetch>[0]) {
  window.history.replaceState(null, '', path);
  const fake = fakeFetch(routes);
  const view = render(<V2App api={new ApiClient(fake.fetch)} createSocket={FakeSocket.create} />);
  return { ...fake, ...view };
}

function signIn(username = 'ada', password = 'secret-password') {
  fireEvent.change(screen.getByLabelText('Username'), { target: { value: username } });
  fireEvent.change(screen.getByLabelText('Password'), { target: { value: password } });
  fireEvent.click(screen.getByRole('button', { name: 'Sign in' }));
}

beforeEach(() => {
  FakeSocket.instances = [];
  window.localStorage.clear();
});

describe('the v2 application', () => {
  it('sends a signed-out visitor to login and back to the page they asked for', async () => {
    let signedIn = false;
    const { container } = start(`/workspaces/${DEFAULT_WORKSPACE}/members`, {
      'GET /api/v2/session': () => (signedIn ? json(200, session()) : problem(401, 'UNAUTHENTICATED')),
      'POST /api/v2/session': () => { signedIn = true; return json(200, session()); },
      [`GET /api/v2/workspaces/${DEFAULT_WORKSPACE}/members`]: () => json(200, membersPage),
    });

    await screen.findByRole('heading', { name: 'Sign in to DataOrbit' });
    expect(window.location.pathname).toBe('/login');
    expect(new URLSearchParams(window.location.search).get('next')).toBe(`/workspaces/${DEFAULT_WORKSPACE}/members`);
    await expectNoAxeViolations(container);

    signIn();

    await screen.findByRole('heading', { name: 'Members of Default' });
    expect(window.location.pathname).toBe(`/workspaces/${DEFAULT_WORKSPACE}/members`);
  });

  it('returns to login when the session expires, without losing the current route', async () => {
    let expired = false;
    start(`/workspaces/${DEFAULT_WORKSPACE}/members`, {
      'GET /api/v2/session': () => json(200, session()),
      'POST /api/v2/session': () => { expired = false; return json(200, session()); },
      [`GET /api/v2/workspaces/${DEFAULT_WORKSPACE}/members`]: () => (expired ? problem(401, 'SESSION_EXPIRED') : json(200, membersPage)),
      [`POST /api/v2/workspaces/${DEFAULT_WORKSPACE}/members/44444444-4444-4444-8444-444444444444/role`]: () => problem(401, 'SESSION_EXPIRED'),
    });
    await screen.findByRole('cell', { name: 'Grace Hopper' });

    expired = true;
    fireEvent.change(screen.getByLabelText('Role of Grace Hopper'), { target: { value: 'MEMBER' } });

    await screen.findByText('The session ended. Sign in again to continue where you were.');
    expect(window.location.pathname).toBe('/login');
    signIn();
    await screen.findByRole('heading', { name: 'Members of Default' });
    expect(window.location.pathname).toBe(`/workspaces/${DEFAULT_WORKSPACE}/members`);
  });

  it('the workspace switcher lists only the account\'s workspaces and switches between them', async () => {
    const { container } = start('/', { 'GET /api/v2/session': () => json(200, session()) });

    const switcher = await screen.findByLabelText('Workspace');
    const options = within(switcher).getAllByRole('option').map((option) => option.textContent);
    expect(options).toEqual(['Default', 'Finance']);
    expect(screen.getByRole('heading', { name: 'Overview of Default' })).toBeInTheDocument();
    await expectNoAxeViolations(container);

    fireEvent.change(switcher, { target: { value: FINANCE_WORKSPACE } });

    await screen.findByRole('heading', { name: 'Overview of Finance' });
    expect(screen.getByText('Your role: Viewer')).toBeInTheDocument();
    act(() => { FakeSocket.latest().open(); });
    expect(JSON.parse(FakeSocket.latest().sent[0] ?? '{}')).toMatchObject({ type: 'subscribe', workspaceId: FINANCE_WORKSPACE });
  });

  it('a workspace the account is not a member of is not shown', async () => {
    start('/workspaces/99999999-9999-4999-8999-999999999999', { 'GET /api/v2/session': () => json(200, session()) });
    expect(await screen.findByRole('alert')).toHaveTextContent('The workspace does not exist or is not available.');
  });

  it('shows live activity, pauses while disconnected and recovers after reconnecting', async () => {
    start('/', { 'GET /api/v2/session': () => json(200, session()) });
    await screen.findByRole('heading', { name: 'Overview of Default' });
    const status = () => screen.getAllByRole('status').find((element) => element.classList.contains('do-live'));

    act(() => {
      FakeSocket.latest().open();
      FakeSocket.latest().receive({ type: 'subscribed', workspaceId: DEFAULT_WORKSPACE, topics: ['members'] });
    });
    expect(status()).toHaveTextContent('Live updates on');
    act(() => {
      FakeSocket.latest().receive({ type: 'event', event: { eventId: 'e1', type: 'identity.membership.added', sequence: 3,
        occurredAt: '2026-12-12T12:00:00Z', workspaceId: DEFAULT_WORKSPACE, correlationId: 'c', subject: null, data: {} } });
    });
    expect(screen.getByText(/identity\.membership\.added at/)).toBeInTheDocument();

    act(() => { FakeSocket.latest().drop(); });
    expect(status()).toHaveTextContent('Live updates paused, reconnecting');

    await waitFor(() => { expect(FakeSocket.instances).toHaveLength(2); }, { timeout: 2500 });
    act(() => {
      FakeSocket.latest().open();
      FakeSocket.latest().receive({ type: 'subscribed', workspaceId: DEFAULT_WORKSPACE, topics: ['members'] });
    });
    expect(status()).toHaveTextContent('Live updates on');
  });

  it('explains a rate-limited sign-in with the waiting time', async () => {
    start('/login', {
      'GET /api/v2/session': () => problem(401, 'UNAUTHENTICATED'),
      'POST /api/v2/session': () => {
        const response = problem(429, 'LOGIN_RATE_LIMITED');
        response.headers.set('Retry-After', '30');
        return response;
      },
    });
    await screen.findByRole('heading', { name: 'Sign in to DataOrbit' });

    signIn();

    expect(await screen.findByRole('alert')).toHaveTextContent('Too many failed sign-ins. Try again in 30 seconds.');
    expect(screen.getByLabelText('Password')).toHaveValue('');
  });

  it('asks for missing fields next to them and in a summary', async () => {
    start('/login', { 'GET /api/v2/session': () => problem(401, 'UNAUTHENTICATED') });
    await screen.findByRole('heading', { name: 'Sign in to DataOrbit' });

    fireEvent.click(screen.getByRole('button', { name: 'Sign in' }));

    expect(screen.getByRole('alert')).toHaveTextContent('There is a problem');
    expect(screen.getByLabelText('Username')).toHaveAttribute('aria-invalid', 'true');
    expect(screen.getByLabelText('Password')).toHaveAttribute('aria-invalid', 'true');
  });

  it('administrators manage members with a confirmation; viewers only see them', async () => {
    const { container, calls } = start(`/workspaces/${DEFAULT_WORKSPACE}/members`, {
      'GET /api/v2/session': () => json(200, session()),
      [`GET /api/v2/workspaces/${DEFAULT_WORKSPACE}/members`]: () => json(200, membersPage),
      [`GET /api/v2/workspaces/${FINANCE_WORKSPACE}/members`]: () => json(200, membersPage),
      [`DELETE /api/v2/workspaces/${DEFAULT_WORKSPACE}/members/44444444-4444-4444-8444-444444444444`]: () => json(204, null),
    });
    await screen.findByRole('cell', { name: 'Grace Hopper' });
    await expectNoAxeViolations(container);

    fireEvent.click(screen.getByRole('button', { name: 'Remove Grace Hopper' }));
    const dialog = screen.getByRole('dialog', { name: 'Remove Grace Hopper' });
    expect(dialog).toHaveTextContent('loses access to this workspace at once');
    fireEvent.click(within(dialog).getByRole('button', { name: 'Remove Grace Hopper' }));
    await waitFor(() => { expect(calls.some((call) => call.method === 'DELETE')).toBe(true); });
    expect(await screen.findByText('Grace Hopper was removed.')).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText('Workspace'), { target: { value: FINANCE_WORKSPACE } });
    fireEvent.click(screen.getByRole('link', { name: 'Members' }));
    await screen.findByRole('heading', { name: 'Members of Finance' });
    await screen.findByRole('cell', { name: 'Grace Hopper' });
    expect(screen.queryByRole('button', { name: /Remove/ })).toBeNull();
    expect(screen.queryByLabelText('Role of Grace Hopper')).toBeNull();
  });

  it('signs out from the account menu', async () => {
    const { calls } = start('/', {
      'GET /api/v2/session': () => json(200, session()),
      'DELETE /api/v2/session': () => json(204, null),
    });
    const menu = await screen.findByRole('button', { name: 'Account menu for Ada Lovelace' });
    expect(menu).toHaveAttribute('aria-expanded', 'false');

    fireEvent.click(menu);
    expect(menu).toHaveAttribute('aria-expanded', 'true');
    fireEvent.click(screen.getByRole('button', { name: 'Sign out' }));

    await screen.findByText('Signed out.');
    const signOut = calls.find((call) => call.method === 'DELETE');
    expect((signOut?.init.headers as Record<string, string>)['X-CSRF-Token']).toBe('csrf-token-1');
  });
});
