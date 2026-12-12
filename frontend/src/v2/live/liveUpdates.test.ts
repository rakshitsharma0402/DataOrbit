import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { FakeSocket } from '../test/fakes.ts';
import { backoffDelay, LiveConnection, type LiveStatus } from './liveUpdates.ts';

const WS = '11111111-1111-4111-8111-111111111111';

function event(sequence: number) {
  return { type: 'event', event: { eventId: `e${String(sequence)}`, type: 'identity.membership.added', sequence, workspaceId: WS } };
}

describe('LiveConnection', () => {
  beforeEach(() => {
    vi.useFakeTimers();
    FakeSocket.instances = [];
  });
  afterEach(() => {
    vi.useRealTimers();
  });

  function connect() {
    const statuses: LiveStatus[] = [];
    const events: number[] = [];
    const handlers = { onEvent: vi.fn((e: { sequence: number }) => { events.push(e.sequence); }), onReconnect: vi.fn(), onEnded: vi.fn() };
    const connection = new LiveConnection({ workspaceId: WS, topics: ['members'], ...handlers }, (s) => { statuses.push(s); }, FakeSocket.create);
    connection.start();
    return { connection, statuses, events, handlers };
  }

  it('subscribes after connecting and answers pings', () => {
    const { statuses } = connect();
    const socket = FakeSocket.latest();
    socket.open();
    socket.receive({ type: 'subscribed', workspaceId: WS, topics: ['members'] });
    socket.receive({ type: 'ping' });

    expect(socket.url).toMatch(/^ws:\/\/.*\/api\/v2\/ws$/);
    expect(JSON.parse(socket.sent[0] ?? '{}')).toEqual({ type: 'subscribe', workspaceId: WS, topics: ['members'] });
    expect(socket.sent[1]).toBe('{"type":"pong"}');
    expect(statuses).toEqual(['connecting', 'live']);
  });

  it('applies events in sequence order and ignores old or repeated ones', () => {
    const { events } = connect();
    const socket = FakeSocket.latest();
    socket.open();
    socket.receive({ type: 'subscribed' });
    socket.receive(event(5));
    socket.receive(event(5));
    socket.receive(event(4));
    socket.receive(event(7));

    expect(events).toEqual([5, 7]);
  });

  it('shows paused while disconnected, reconnects with backoff and re-fetches after reconnecting', () => {
    const { statuses, handlers } = connect();
    FakeSocket.latest().open();
    FakeSocket.latest().receive({ type: 'subscribed' });

    FakeSocket.latest().drop();
    expect(statuses.at(-1)).toBe('paused');
    vi.advanceTimersByTime(999);
    expect(FakeSocket.instances).toHaveLength(1);
    vi.advanceTimersByTime(1);
    expect(FakeSocket.instances).toHaveLength(2);
    FakeSocket.latest().drop();
    vi.advanceTimersByTime(2000);
    expect(FakeSocket.instances).toHaveLength(3);

    FakeSocket.latest().open();
    FakeSocket.latest().receive({ type: 'subscribed' });
    expect(statuses.at(-1)).toBe('live');
    expect(handlers.onReconnect).toHaveBeenCalledOnce();
  });

  it('stops without reconnecting when the server ends the session or the access', () => {
    const { handlers } = connect();
    FakeSocket.latest().open();
    FakeSocket.latest().drop(4403);
    vi.advanceTimersByTime(60_000);

    expect(handlers.onEnded).toHaveBeenCalledWith(4403);
    expect(FakeSocket.instances).toHaveLength(1);
  });

  it('backs off from 1 s doubling up to 30 s', () => {
    expect([0, 1, 2, 3, 4, 5, 6].map(backoffDelay)).toEqual([1000, 2000, 4000, 8000, 16000, 30000, 30000]);
  });
});
