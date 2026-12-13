import { useEffect, useRef, useState } from 'react';

import type { EventEnvelope, JobProgress } from '../api/types.ts';

export type LiveStatus = 'connecting' | 'live' | 'paused';

export type Topic = 'jobs' | 'ingestion' | 'assets' | 'pipelines' | 'members';

interface Options {
  workspaceId: string;
  topics: readonly Topic[];
  onEvent: (event: EventEnvelope) => void;
  /** Called for measured job progress, in memory only; losing one changes nothing. */
  onProgress?: (progress: JobProgress) => void;
  /** Called after a reconnect: re-fetch through REST, events alone may have been missed. */
  onReconnect: () => void;
  /** Called when the server ends the connection for a lost session (4401) or access (4403). */
  onEnded: (code: 4401 | 4403) => void;
}

const FIRST_DELAY_MS = 1_000;
const MAX_DELAY_MS = 30_000;

/** The reconnect delay after {@code attempt} failures: 1 s doubling up to 30 s (specification 05, section 6). */
export function backoffDelay(attempt: number): number {
  return Math.min(MAX_DELAY_MS, FIRST_DELAY_MS * 2 ** attempt);
}

/** The WebSocket address of the live-update channel on the page's own origin. */
export function liveUpdatesUrl(location: Location = window.location): string {
  return `${location.protocol === 'https:' ? 'wss:' : 'ws:'}//${location.host}/api/v2/ws`;
}

/**
 * One live-update connection for a workspace (specification 05, section 6). It subscribes after
 * connecting, answers pings, ignores events whose {@code sequence} is not newer than the last one
 * applied, and reconnects with exponential backoff while showing "paused". The server is the
 * source of truth: after every reconnect the page re-fetches through REST.
 */
export class LiveConnection {
  private socket: WebSocket | null = null;
  private attempt = 0;
  private timer: ReturnType<typeof setTimeout> | null = null;
  private lastSequence = 0;
  private connectedBefore = false;
  private stopped = false;

  constructor(
    private readonly options: Options,
    private readonly onStatus: (status: LiveStatus) => void,
    private readonly createSocket: (url: string) => WebSocket = (url) => new WebSocket(url),
  ) {}

  start(): void {
    this.open();
  }

  stop(): void {
    this.stopped = true;
    if (this.timer !== null) {
      clearTimeout(this.timer);
    }
    this.socket?.close(1000);
    this.socket = null;
  }

  private open(): void {
    this.onStatus(this.connectedBefore ? 'paused' : 'connecting');
    const socket = this.createSocket(liveUpdatesUrl());
    this.socket = socket;
    socket.addEventListener('open', () => {
      socket.send(JSON.stringify({ type: 'subscribe', workspaceId: this.options.workspaceId, topics: this.options.topics }));
    });
    socket.addEventListener('message', (message: MessageEvent<string>) => {
      this.receive(socket, message.data);
    });
    socket.addEventListener('close', (close: CloseEvent) => {
      if (this.socket !== socket || this.stopped) {
        return;
      }
      this.socket = null;
      if (close.code === 4401 || close.code === 4403) {
        this.stopped = true;
        this.onStatus('paused');
        this.options.onEnded(close.code);
        return;
      }
      this.onStatus('paused');
      this.timer = setTimeout(() => {
        this.open();
      }, backoffDelay(this.attempt));
      this.attempt += 1;
    });
  }

  private receive(socket: WebSocket, data: string): void {
    let message: { type?: string; event?: EventEnvelope } & Partial<JobProgress>;
    try {
      message = JSON.parse(data) as typeof message;
    } catch {
      return;
    }
    switch (message.type) {
      case 'subscribed':
        this.attempt = 0;
        this.onStatus('live');
        if (this.connectedBefore) {
          this.options.onReconnect();
        }
        this.connectedBefore = true;
        break;
      case 'progress':
        if (typeof message.jobId === 'string' && typeof message.step === 'string' && typeof message.workspaceId === 'string') {
          this.options.onProgress?.({
            workspaceId: message.workspaceId,
            jobId: message.jobId,
            step: message.step,
            ...(typeof message.percent === 'number' ? { percent: message.percent } : {}),
          });
        }
        break;
      case 'ping':
        socket.send(JSON.stringify({ type: 'pong' }));
        break;
      case 'event':
        if (message.event !== undefined && message.event.sequence > this.lastSequence) {
          this.lastSequence = message.event.sequence;
          this.options.onEvent(message.event);
        }
        break;
      default:
        break;
    }
  }
}

/** Keeps a {@link LiveConnection} open for the workspace while the component is mounted. */
export function useLiveUpdates(
  workspaceId: string,
  topics: readonly Topic[],
  handlers: Omit<Options, 'workspaceId' | 'topics'>,
  createSocket?: (url: string) => WebSocket,
): LiveStatus {
  const [status, setStatus] = useState<LiveStatus>('connecting');
  const latest = useRef(handlers);
  useEffect(() => {
    latest.current = handlers;
  });
  const topicKey = topics.join(',');

  useEffect(() => {
    const connection = new LiveConnection(
      {
        workspaceId,
        topics: topicKey.split(',') as Topic[],
        onEvent: (event) => {
          latest.current.onEvent(event);
        },
        onProgress: (progress) => {
          latest.current.onProgress?.(progress);
        },
        onReconnect: () => {
          latest.current.onReconnect();
        },
        onEnded: (code) => {
          latest.current.onEnded(code);
        },
      },
      setStatus,
      createSocket,
    );
    connection.start();
    return () => {
      connection.stop();
    };
  }, [workspaceId, topicKey, createSocket]);

  return status;
}
