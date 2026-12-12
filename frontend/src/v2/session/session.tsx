import { type ReactNode, useCallback, useEffect, useMemo, useState } from 'react';

import { ApiClient, ApiError } from '../api/client.ts';
import type { Session } from '../api/types.ts';
import { loginPath, navigate } from '../router.ts';
import { SessionContext, type SessionState } from './context.ts';

/**
 * Holds the signed-in session. At start-up it asks {@code GET /api/v2/session}; when any request
 * later answers 401 (the session expired or was ended elsewhere), it forgets the session and goes to
 * the login page with the current route as {@code next}, so signing in again returns there
 * (issue #99).
 */
export function SessionProvider({ api, children }: { api: ApiClient; children: ReactNode }) {
  const [state, setState] = useState<SessionState>({ status: 'loading' });

  const accept = useCallback(
    (session: Session) => {
      api.setCsrfToken(session.csrfToken);
      setState({ status: 'signedIn', session });
    },
    [api],
  );

  const forget = useCallback(() => {
    api.setCsrfToken(null);
    setState({ status: 'signedOut' });
  }, [api]);

  const expire = useCallback(() => {
    const here = window.location.pathname + window.location.search;
    forget();
    navigate(loginPath(here, 'expired'), true);
  }, [forget]);

  useEffect(() => {
    api.setUnauthenticatedHandler(expire);
    let cancelled = false;
    api
      .request<Session>('GET', '/api/v2/session', undefined, {}, true)
      .then((session) => {
        if (!cancelled) {
          accept(session);
        }
      })
      .catch(() => {
        if (!cancelled) {
          forget();
        }
      });
    return () => {
      cancelled = true;
    };
  }, [api, accept, forget, expire]);

  const signIn = useCallback(
    async (username: string, password: string) => {
      accept(await api.post<Session>('/api/v2/session', { username, password }));
    },
    [api, accept],
  );

  const signOut = useCallback(async () => {
    try {
      await api.delete('/api/v2/session');
    } catch (error) {
      if (!(error instanceof ApiError)) {
        throw error;
      }
    }
    forget();
    navigate(loginPath('/', 'signedOut'), true);
  }, [api, forget]);

  const refresh = useCallback(async () => {
    try {
      accept(await api.request<Session>('GET', '/api/v2/session', undefined, {}, true));
    } catch {
      forget();
    }
  }, [api, accept, forget]);

  const value = useMemo(
    () => ({ state, api, signIn, signOut, refresh, expire }),
    [state, api, signIn, signOut, refresh, expire],
  );
  return <SessionContext.Provider value={value}>{children}</SessionContext.Provider>;
}
