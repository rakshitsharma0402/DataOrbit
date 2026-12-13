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

  it('sends a merge patch with If-Match and streams uploads as bytes without an Idempotency-Key', async () => {
    const { fetch, calls } = fakeFetch({
      'PATCH /api/v2/workspaces/w/assets/a': () => json(200, {}),
      'POST /api/v2/workspaces/w/assets/a/versions': () => json(201, {}),
    });
    const api = new ApiClient(fetch);
    api.setCsrfToken('csrf-1');
    const file = new Blob(['id\n1\n']);

    await api.patch('/api/v2/workspaces/w/assets/a', { tags: [] }, '"etag-1"');
    await api.upload('/api/v2/workspaces/w/assets/a/versions?format=csv', file);

    const [patch, upload] = calls.map((call) => ({ headers: call.init.headers as Record<string, string>, body: call.init.body }));
    expect(patch?.headers).toMatchObject({ 'If-Match': '"etag-1"', 'Content-Type': 'application/merge-patch+json', 'X-CSRF-Token': 'csrf-1' });
    expect(patch?.body).toBe('{"tags":[]}');
    expect(upload?.headers).toMatchObject({ 'Content-Type': 'application/octet-stream', 'X-CSRF-Token': 'csrf-1' });
    expect(upload?.headers['Idempotency-Key']).toBeUndefined();
    expect(upload?.body).toBe(file);
  });
  it('streams bytes with measured upload progress and maps a problem response', async () => {
    const sent: { headers: Record<string, string>; body: unknown }[] = [];
    let status = 200;
    class FakeXhr {
      upload: { onprogress: ((event: { lengthComputable: boolean; loaded: number; total: number }) => void) | null } = { onprogress: null };
      onload: (() => void) | null = null;
      onerror: (() => void) | null = null;
      status = 0;
      responseText = '';
      private readonly headers: Record<string, string> = {};
      open(): void { /* recorded by send */ }
      setRequestHeader(name: string, value: string): void { this.headers[name] = value; }
      send(body: unknown): void {
        sent.push({ headers: this.headers, body });
        this.upload.onprogress?.({ lengthComputable: true, loaded: 1, total: 4 });
        this.upload.onprogress?.({ lengthComputable: true, loaded: 4, total: 4 });
        this.status = status;
        this.responseText = status === 200 ? '{"ok":true}' : JSON.stringify({ code: 'UPLOAD_CONFLICT', status: 409, title: 'x', type: 'x' });
        this.onload?.();
      }
    }
    const api = new ApiClient(undefined, () => new FakeXhr() as unknown as XMLHttpRequest);
    api.setCsrfToken('csrf-1');
    const progress: number[] = [];
    const blob = new Blob(['abcd']);

    await expect(api.putBytes('/api/v2/x/content', blob, {}, (percent) => { progress.push(percent); })).resolves.toEqual({ ok: true });
    expect(progress).toEqual([25, 100]);
    expect(sent[0]?.headers).toMatchObject({ 'Content-Type': 'application/octet-stream', 'X-CSRF-Token': 'csrf-1' });
    expect(sent[0]?.body).toBe(blob);

    status = 409;
    const failure = await api.putBytes('/api/v2/x/content', blob, {}, () => undefined).catch((error: unknown) => error);
    expect(failure).toBeInstanceOf(ApiError);
    expect((failure as ApiError).code).toBe('UPLOAD_CONFLICT');
  });
});
