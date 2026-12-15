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

  it('maps catalog paths to the asset list, asset and version pages', () => {
    const asset = '55555555-5555-4555-8555-555555555555';
    expect(routeOf(`/workspaces/${WS}/assets?q=orders`)).toEqual({ page: 'assets', workspaceId: WS });
    expect(routeOf(`/workspaces/${WS}/assets/${asset}`)).toEqual({ page: 'asset', workspaceId: WS, assetId: asset });
    expect(routeOf(`/workspaces/${WS}/assets/${asset}/versions/12`))
      .toEqual({ page: 'version', workspaceId: WS, assetId: asset, versionNumber: 12 });
    expect(routeOf(`/workspaces/${WS}/assets/${asset}/versions/12/lineage`))
      .toEqual({ page: 'lineage', workspaceId: WS, assetId: asset, versionNumber: 12 });
    expect(routeOf(`/workspaces/${WS}/delivery`)).toEqual({ page: 'delivery', workspaceId: WS });
    expect(routeOf(`/workspaces/${WS}/audit`)).toEqual({ page: 'audit', workspaceId: WS });
    expect(routeOf(`/workspaces/${WS}/assets/${asset}/versions/0`)).toEqual({ page: 'notFound' });
    expect(routeOf(`/workspaces/${WS}/assets/not-an-id`)).toEqual({ page: 'notFound' });
  });

  it('maps ingestion and review paths', () => {
    const request = '99999999-9999-4999-8999-999999999999';
    expect(routeOf(`/workspaces/${WS}/ingestion`)).toEqual({ page: 'ingestions', workspaceId: WS });
    expect(routeOf(`/workspaces/${WS}/ingestion/new`)).toEqual({ page: 'newIngestion', workspaceId: WS });
    expect(routeOf(`/workspaces/${WS}/ingestion/${request}`)).toEqual({ page: 'ingestion', workspaceId: WS, requestId: request });
    expect(routeOf(`/workspaces/${WS}/ingestion/other`)).toEqual({ page: 'notFound' });
    expect(routeOf(`/workspaces/${WS}/review`)).toEqual({ page: 'review', workspaceId: WS });
  });

  it('maps pipeline and run paths', () => {
    const pipeline = '77777777-7777-4777-8777-777777777777';
    const run = '88888888-8888-4888-8888-888888888888';
    expect(routeOf(`/workspaces/${WS}/pipelines`)).toEqual({ page: 'pipelines', workspaceId: WS });
    expect(routeOf(`/workspaces/${WS}/pipelines/new`)).toEqual({ page: 'newPipeline', workspaceId: WS });
    expect(routeOf(`/workspaces/${WS}/pipelines/${pipeline}`)).toEqual({ page: 'pipeline', workspaceId: WS, pipelineId: pipeline });
    expect(routeOf(`/workspaces/${WS}/pipelines/${pipeline}/runs/${run}`))
      .toEqual({ page: 'run', workspaceId: WS, pipelineId: pipeline, runId: run });
    expect(routeOf(`/workspaces/${WS}/pipelines/new/runs/${run}`)).toEqual({ page: 'notFound' });
    expect(routeOf(`/workspaces/${WS}/pipelines/other`)).toEqual({ page: 'notFound' });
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
