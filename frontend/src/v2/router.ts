import { useSyncExternalStore } from 'react';

/**
 * A minimal router on the History API: the route is the URL path, so a reload, a bookmark or a
 * return from the login page lands on the same page. No routing library is needed for the few
 * pages of the shell and the catalog.
 */
const listeners = new Set<() => void>();

function subscribe(listener: () => void): () => void {
  listeners.add(listener);
  window.addEventListener('popstate', listener);
  return () => {
    listeners.delete(listener);
    window.removeEventListener('popstate', listener);
  };
}

function snapshot(): string {
  return window.location.pathname + window.location.search;
}

/** The current path with its query. */
export function useLocation(): string {
  return useSyncExternalStore(subscribe, snapshot);
}

/** Goes to a path; {@code replace} does not add a history entry. */
export function navigate(to: string, replace = false): void {
  if (to === snapshot()) {
    return;
  }
  if (replace) {
    window.history.replaceState(null, '', to);
  } else {
    window.history.pushState(null, '', to);
  }
  listeners.forEach((listener) => {
    listener();
  });
}

/** The login page's address that returns to {@code from} after signing in. */
export function loginPath(from: string, reason?: 'expired' | 'signedOut'): string {
  const query = new URLSearchParams();
  if (from !== '/' && !from.startsWith('/login')) {
    query.set('next', from);
  }
  if (reason !== undefined) {
    query.set('reason', reason);
  }
  const text = query.toString();
  return text === '' ? '/login' : `/login?${text}`;
}

/** Where to go after signing in: the {@code next} parameter if it is a local path, else home. */
export function returnPath(search: string): string {
  const next = new URLSearchParams(search).get('next');
  return next !== null && next.startsWith('/') && !next.startsWith('//') && !next.startsWith('/login') ? next : '/';
}

export type Route =
  | { page: 'login' }
  | { page: 'home'; workspaceId: string | null }
  | { page: 'members'; workspaceId: string }
  | { page: 'assets'; workspaceId: string }
  | { page: 'asset'; workspaceId: string; assetId: string }
  | { page: 'version'; workspaceId: string; assetId: string; versionNumber: number }
  | { page: 'lineage'; workspaceId: string; assetId: string; versionNumber: number }
  | { page: 'ingestions'; workspaceId: string }
  | { page: 'newIngestion'; workspaceId: string }
  | { page: 'ingestion'; workspaceId: string; requestId: string }
  | { page: 'review'; workspaceId: string }
  | { page: 'pipelines'; workspaceId: string }
  | { page: 'newPipeline'; workspaceId: string }
  | { page: 'pipeline'; workspaceId: string; pipelineId: string }
  | { page: 'run'; workspaceId: string; pipelineId: string; runId: string }
  | { page: 'delivery'; workspaceId: string }
  | { page: 'audit'; workspaceId: string }
  | { page: 'admin' }
  | { page: 'notFound' };

/** The page a path shows. */
export function routeOf(location: string): Route {
  const path = location.split('?')[0] ?? '/';
  if (path === '/login') {
    return { page: 'login' };
  }
  if (path === '/' || path === '') {
    return { page: 'home', workspaceId: null };
  }
  if (path === '/admin') {
    return { page: 'admin' };
  }
  const catalog = /^\/workspaces\/([0-9a-f-]{36})\/assets(?:\/([0-9a-f-]{36})(?:\/versions\/([1-9][0-9]{0,8})(\/lineage)?)?)?$/.exec(path);
  if (catalog?.[1] !== undefined) {
    const [, workspaceId, assetId, versionNumber, lineage] = catalog;
    if (assetId === undefined) {
      return { page: 'assets', workspaceId };
    }
    if (versionNumber === undefined) {
      return { page: 'asset', workspaceId, assetId };
    }
    return lineage === undefined
      ? { page: 'version', workspaceId, assetId, versionNumber: Number(versionNumber) }
      : { page: 'lineage', workspaceId, assetId, versionNumber: Number(versionNumber) };
  }
  const ingestion = /^\/workspaces\/([0-9a-f-]{36})\/ingestion(?:\/(new|[0-9a-f-]{36}))?$/.exec(path);
  if (ingestion?.[1] !== undefined) {
    const [, workspaceId, rest] = ingestion;
    if (rest === undefined) {
      return { page: 'ingestions', workspaceId };
    }
    return rest === 'new' ? { page: 'newIngestion', workspaceId } : { page: 'ingestion', workspaceId, requestId: rest };
  }
  const pipelines = /^\/workspaces\/([0-9a-f-]{36})\/pipelines(?:\/(new|[0-9a-f-]{36})(?:\/runs\/([0-9a-f-]{36}))?)?$/.exec(path);
  if (pipelines?.[1] !== undefined) {
    const [, workspaceId, pipelineId, runId] = pipelines;
    if (pipelineId === undefined) {
      return { page: 'pipelines', workspaceId };
    }
    if (pipelineId === 'new') {
      return runId === undefined ? { page: 'newPipeline', workspaceId } : { page: 'notFound' };
    }
    return runId === undefined ? { page: 'pipeline', workspaceId, pipelineId } : { page: 'run', workspaceId, pipelineId, runId };
  }
  const delivery = /^\/workspaces\/([0-9a-f-]{36})\/delivery$/.exec(path);
  if (delivery?.[1] !== undefined) {
    return { page: 'delivery', workspaceId: delivery[1] };
  }
  const audit = /^\/workspaces\/([0-9a-f-]{36})\/audit$/.exec(path);
  if (audit?.[1] !== undefined) {
    return { page: 'audit', workspaceId: audit[1] };
  }
  const review = /^\/workspaces\/([0-9a-f-]{36})\/review$/.exec(path);
  if (review?.[1] !== undefined) {
    return { page: 'review', workspaceId: review[1] };
  }
  const workspace = /^\/workspaces\/([0-9a-f-]{36})(\/members)?$/.exec(path);
  if (workspace?.[1] !== undefined) {
    return workspace[2] === undefined
      ? { page: 'home', workspaceId: workspace[1] }
      : { page: 'members', workspaceId: workspace[1] };
  }
  return { page: 'notFound' };
}
