import { describe, expect, it, vi } from 'vitest';

import { fakeFetch, json, problem } from '../test/fakes.ts';
import { ApiClient, ApiError } from './client.ts';
import { messageFor } from './errors.ts';

describe('ApiClient', () => {
  it('sends the CSRF token on unsafe methods only and an Idempotency-Key on every POST', async () => {
    const { fetch, calls } = fakeFetch({
      'GET /api/v2/workspaces': () => json(200, { items: [] }),
      'POST /api/v2/workspaces': () => json(201, {}),
      'DELETE /api/v2/session': () => json(204, null),
    });
    const api = new ApiClient(fetch);
    api.setCsrfToken('csrf-1');

    await api.get('/api/v2/workspaces');
    await api.post('/api/v2/workspaces', { slug: 'a', name: 'A' });
    await api.post('/api/v2/workspaces', { slug: 'a', name: 'A' });
    await api.delete('/api/v2/session');

    const headers = calls.map((call) => call.init.headers as Record<string, string>);
    expect(headers[0]?.['X-CSRF-Token']).toBeUndefined();
    expect(headers[1]?.['X-CSRF-Token']).toBe('csrf-1');
    expect(headers[1]?.['Idempotency-Key']).toMatch(/^[0-9a-f-]{36}$/);
    expect(headers[2]?.['Idempotency-Key']).not.toBe(headers[1]?.['Idempotency-Key']);
    expect(headers[3]?.['X-CSRF-Token']).toBe('csrf-1');
    expect(calls.every((call) => call.init.credentials === 'same-origin')).toBe(true);
  });

  it('turns problem documents into errors with their code and reports 401 to the session', async () => {
    const { fetch } = fakeFetch({
      'GET /api/v2/workspaces': () => problem(401, 'SESSION_EXPIRED'),
      'POST /api/v2/session': () => problem(429, 'LOGIN_RATE_LIMITED', {}),
    });
    const api = new ApiClient(fetch);
    const expired = vi.fn();
    api.setUnauthenticatedHandler(expired);

    await expect(api.get('/api/v2/workspaces')).rejects.toMatchObject({ status: 401, code: 'SESSION_EXPIRED' });
    expect(expired).toHaveBeenCalledWith('SESSION_EXPIRED');

    const rateLimited = await api.post('/api/v2/session', {}).catch((error: unknown) => error);
    expect(rateLimited).toBeInstanceOf(ApiError);
    expect(expired).toHaveBeenCalledOnce();
  });

  it('reads Retry-After for the rate-limit message', async () => {
    const { fetch } = fakeFetch({
      'POST /api/v2/session': () => {
        const response = problem(429, 'LOGIN_RATE_LIMITED');
        response.headers.set('Retry-After', '42');
        return response;
      },
    });
    const error = await new ApiClient(fetch).post('/api/v2/session', {}).catch((failure: unknown) => failure);
    expect(messageFor(error)).toBe('Too many failed sign-ins. Try again in 42 seconds.');
  });

  it('reports a network failure as status 0 with its own message', async () => {
    const api = new ApiClient(() => Promise.reject(new TypeError('Failed to fetch')));
    const error = await api.get('/api/v2/version').catch((failure: unknown) => failure);
    expect(error).toMatchObject({ status: 0, code: 'NETWORK' });
    expect(messageFor(error)).toContain('could not be reached');
  });
});
