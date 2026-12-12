import { createContext, useContext, useEffect, useRef } from 'react';

import type { EventEnvelope } from '../api/types.ts';
import type { LiveStatus } from './liveUpdates.ts';

export interface Listener {
  onEvent: (event: EventEnvelope) => void;
  onReconnect: () => void;
}

interface LiveValue {
  status: LiveStatus;
  subscribe: (listener: Listener) => () => void;
}

export const LiveContext = createContext<LiveValue>({ status: 'connecting', subscribe: () => () => undefined });

export function useLiveStatus(): LiveStatus {
  return useContext(LiveContext).status;
}

/** Calls the handlers for events of the current workspace and after each reconnect. */
export function useLiveEvents(onEvent: (event: EventEnvelope) => void, onReconnect: () => void): void {
  const { subscribe } = useContext(LiveContext);
  const latest = useRef({ onEvent, onReconnect });
  useEffect(() => {
    latest.current = { onEvent, onReconnect };
  });
  useEffect(
    () =>
      subscribe({
        onEvent: (event) => {
          latest.current.onEvent(event);
        },
        onReconnect: () => {
          latest.current.onReconnect();
        },
      }),
    [subscribe],
  );
}
