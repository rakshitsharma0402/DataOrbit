import { createContext, useContext } from 'react';

import type { ApiClient } from '../api/client.ts';
import type { Session } from '../api/types.ts';

export type SessionState =
  | { status: 'loading' }
  | { status: 'signedOut' }
  | { status: 'signedIn'; session: Session };

export interface SessionValue {
  state: SessionState;
  api: ApiClient;
  signIn: (username: string, password: string) => Promise<void>;
  signOut: () => Promise<void>;
  /** Reloads the session (for example after a membership change). */
  refresh: () => Promise<void>;
  /** Forgets an ended session and goes to the login page, keeping the current route. */
  expire: () => void;
}

export const SessionContext = createContext<SessionValue | null>(null);

export function useSession(): SessionValue {
  const value = useContext(SessionContext);
  if (value === null) {
    throw new Error('useSession outside SessionProvider');
  }
  return value;
}

/** The signed-in session; only for pages inside the application frame. */
export function useSignedIn(): Session {
  const { state } = useSession();
  if (state.status !== 'signedIn') {
    throw new Error('useSignedIn without a session');
  }
  return state.session;
}
