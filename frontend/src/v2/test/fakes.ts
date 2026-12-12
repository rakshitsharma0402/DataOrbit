import { vi } from 'vitest';

import type { Session } from '../api/types.ts';

export const DEFAULT_WORKSPACE = '11111111-1111-4111-8111-111111111111';
export const FINANCE_WORKSPACE = '22222222-2222-4222-8222-222222222222';

export function session(overrides: Partial<Session> = {}): Session {
  return {
    account: {
      accountId: '33333333-3333-4333-8333-333333333333',
      username: 'ada',
      displayName: 'Ada Lovelace',
      platformAdmin: false,
      active: true,
      createdAt: '2026-12-12T10:00:00Z',
    },
    workspaces: [
      { workspaceId: DEFAULT_WORKSPACE, slug: 'default', name: 'Default', isDefault: true, role: 'ADMINISTRATOR' },
      { workspaceId: FINANCE_WORKSPACE, slug: 'finance', name: 'Finance', isDefault: false, role: 'VIEWER' },
    ],
    csrfToken: 'csrf-token-1',
    expiresAt: '2026-12-12T22:00:00Z',
    ...overrides,
  };
}

export function json(status: number, body: unknown, headers: Record<string, string> = {}): Response {
  return new Response(status === 204 ? null : JSON.stringify(body), {
    status,
    headers: { 'Content-Type': status >= 400 ? 'application/problem+json' : 'application/json', ...headers },
  });
}

export function problem(status: number, code: string, extra: Record<string, unknown> = {}): Response {
  return json(status, { type: `urn:dataorbit:error:${code}`, title: code, status, code, correlationId: 'c0ffee00-0000-4000-8000-000000000000', ...extra });
}

type Route = (init: RequestInit) => Response | Promise<Response>;

/** A fetch that answers by "METHOD path" (query ignored) and records every request. */
export function fakeFetch(routes: Record<string, Route>) {
  const calls: { method: string; path: string; url: string; init: RequestInit }[] = [];
  const fn = vi.fn(async (input: RequestInfo | URL, init: RequestInit = {}) => {
    const method = init.method ?? 'GET';
    const url = typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url;
    const path = url.split('?')[0] ?? url;
    calls.push({ method, path, url, init });
    const route = routes[`${method} ${path}`];
    if (route === undefined) {
      return problem(404, 'RESOURCE_NOT_FOUND');
    }
    return route(init);
  });
  return { fetch: fn as unknown as typeof fetch, calls };
}

/** A controllable stand-in for the browser WebSocket. */
export class FakeSocket extends EventTarget {
  static instances: FakeSocket[] = [];
  readonly sent: string[] = [];
  readyState = 0;

  constructor(readonly url: string) {
    super();
    FakeSocket.instances.push(this);
  }

  send(data: string): void {
    this.sent.push(data);
  }

  close(code = 1000): void {
    this.readyState = 3;
    this.dispatchEvent(Object.assign(new Event('close'), { code }));
  }

  open(): void {
    this.readyState = 1;
    this.dispatchEvent(new Event('open'));
  }

  receive(message: unknown): void {
    this.dispatchEvent(Object.assign(new Event('message'), { data: JSON.stringify(message) }));
  }

  /** The server ends the connection. */
  drop(code = 1006): void {
    this.readyState = 3;
    this.dispatchEvent(Object.assign(new Event('close'), { code }));
  }

  static latest(): FakeSocket {
    const socket = FakeSocket.instances[FakeSocket.instances.length - 1];
    if (socket === undefined) {
      throw new Error('no socket');
    }
    return socket;
  }

  static create = (url: string): WebSocket => new FakeSocket(url) as unknown as WebSocket;
}
