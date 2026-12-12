import { describe, expect, it } from 'vitest';

import { loginPath, returnPath, routeOf } from './router.ts';

const WS = '11111111-1111-4111-8111-111111111111';

describe('router', () => {
  it('maps paths to pages', () => {
    expect(routeOf('/')).toEqual({ page: 'home', workspaceId: null });
    expect(routeOf(`/workspaces/${WS}`)).toEqual({ page: 'home', workspaceId: WS });
    expect(routeOf(`/workspaces/${WS}/members?page=2`)).toEqual({ page: 'members', workspaceId: WS });
    expect(routeOf('/admin')).toEqual({ page: 'admin' });
    expect(routeOf('/login?next=/admin')).toEqual({ page: 'login' });
    expect(routeOf('/nope')).toEqual({ page: 'notFound' });
  });

  it('keeps the route through the login page and only returns to local paths', () => {
    const login = loginPath(`/workspaces/${WS}/members`, 'expired');
    expect(login).toBe(`/login?next=%2Fworkspaces%2F${WS}%2Fmembers&reason=expired`);
    expect(returnPath(login.slice(login.indexOf('?')))).toBe(`/workspaces/${WS}/members`);
    expect(returnPath('?next=https://evil.example')).toBe('/');
    expect(returnPath('?next=//evil.example')).toBe('/');
    expect(returnPath('?next=/login')).toBe('/');
    expect(loginPath('/')).toBe('/login');
  });
});
