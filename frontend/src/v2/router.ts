import { useSyncExternalStore } from 'react';

/**
 * A minimal router on the History API: the route is the URL path, so a reload, a bookmark or a
 * return from the login page lands on the same page. No routing library is needed for the few
 * shell pages of M1.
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
  const workspace = /^\/workspaces\/([0-9a-f-]{36})(\/members)?$/.exec(path);
  if (workspace?.[1] !== undefined) {
    return workspace[2] === undefined
      ? { page: 'home', workspaceId: workspace[1] }
      : { page: 'members', workspaceId: workspace[1] };
  }
  return { page: 'notFound' };
}
