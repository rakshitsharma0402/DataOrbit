import { type ReactNode, useCallback, useMemo, useRef } from 'react';

import { type Listener, LiveContext } from './context.ts';
import { type Topic, useLiveUpdates } from './liveUpdates.ts';

const TOPICS: readonly Topic[] = ['members', 'jobs', 'ingestion', 'assets', 'pipelines'];

/** One live-update connection for the current workspace, shared by the frame and its pages. */
export function LiveProvider({
  workspaceId,
  onEnded,
  createSocket,
  children,
}: {
  workspaceId: string;
  onEnded: (code: 4401 | 4403) => void;
  createSocket?: (url: string) => WebSocket;
  children: ReactNode;
}) {
  const listeners = useRef(new Set<Listener>());
  const status = useLiveUpdates(
    workspaceId,
    TOPICS,
    {
      onEvent: (event) => {
        listeners.current.forEach((listener) => {
          listener.onEvent(event);
        });
      },
      onProgress: (progress) => {
        listeners.current.forEach((listener) => {
          listener.onProgress?.(progress);
        });
      },
      onReconnect: () => {
        listeners.current.forEach((listener) => {
          listener.onReconnect();
        });
      },
      onEnded,
    },
    createSocket,
  );
  const subscribe = useCallback((listener: Listener) => {
    listeners.current.add(listener);
    return () => {
      listeners.current.delete(listener);
    };
  }, []);
  const value = useMemo(() => ({ status, subscribe }), [status, subscribe]);
  return <LiveContext.Provider value={value}>{children}</LiveContext.Provider>;
}
