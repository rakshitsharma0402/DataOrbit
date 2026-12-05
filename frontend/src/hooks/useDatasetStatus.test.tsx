import { act, renderHook } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import type { StatusResponse } from '../types/api.ts';
import { POLL_INTERVAL_MS, useDatasetStatus } from './useDatasetStatus.ts';
import { urlOf } from '../test/urlOf.ts';

const ID = '6e0c9db2-39f9-4acd-86d6-3ce521c29af0';
const STAGED: StatusResponse = {
  datasetId: ID,
  uploadState: 'STAGED',
  disposition: 'NONE',
  jobId: null,
  jobState: null,
  storageTier: null,
  currentStep: null,
  lastError: null,
  cleanupPending: false,
};
const VALIDATING: StatusResponse = { ...STAGED, jobId: 'j', jobState: 'VALIDATING', currentStep: 'Validating' };
const COMPLETED: StatusResponse = {
  ...STAGED,
  jobId: 'j',
  jobState: 'COMPLETED',
  disposition: 'STORED',
  storageTier: 'HOT',
  currentStep: 'Processing completed',
};

function json(body: unknown): Response {
  return new Response(JSON.stringify(body), { status: 200 });
}

/** Answers status reads in order; the last answer repeats. */
function serve(...answers: StatusResponse[]) {
  let i = 0;
  return vi.spyOn(globalThis, 'fetch').mockImplementation(() => {
    const answer = answers[Math.min(i, answers.length - 1)];
    i += 1;
    return Promise.resolve(json(answer));
  });
}

const flush = () => act(async () => {
  await vi.advanceTimersByTimeAsync(0);
});

const wait = (ms: number) => act(async () => {
  await vi.advanceTimersByTimeAsync(ms);
});

describe('useDatasetStatus', () => {
  beforeEach(() => {
    vi.useFakeTimers();
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it('polls while processing is active and stops at a terminal state', async () => {
    const fetchMock = serve(VALIDATING, VALIDATING, COMPLETED);
    const { result } = renderHook(() => useDatasetStatus(ID));

    await flush();
    expect(result.current.status).toEqual(VALIDATING);
    expect(result.current.polling).toBe(true);

    await wait(POLL_INTERVAL_MS);
    await wait(POLL_INTERVAL_MS);
    expect(result.current.status).toEqual(COMPLETED);
    expect(result.current.polling).toBe(false);
    expect(fetchMock).toHaveBeenCalledTimes(3);

    await wait(POLL_INTERVAL_MS * 10);
    expect(fetchMock).toHaveBeenCalledTimes(3);
  });

  it('reads once and does not poll a dataset with nothing in progress', async () => {
    const fetchMock = serve(STAGED);
    const { result } = renderHook(() => useDatasetStatus(ID));

    await flush();
    await wait(POLL_INTERVAL_MS * 5);

    expect(result.current.status).toEqual(STAGED);
    expect(result.current.polling).toBe(false);
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('keeps polling while watching, even before the server shows a job', async () => {
    const fetchMock = serve(STAGED);
    const { result, rerender } = renderHook(({ watching }) => useDatasetStatus(ID, watching), {
      initialProps: { watching: true },
    });

    await flush();
    await wait(POLL_INTERVAL_MS * 2);
    expect(fetchMock).toHaveBeenCalledTimes(3);
    expect(result.current.polling).toBe(true);

    rerender({ watching: false });
    await flush();
    await wait(POLL_INTERVAL_MS * 5);
    expect(fetchMock).toHaveBeenCalledTimes(4);
    expect(result.current.polling).toBe(false);
  });

  it('never overlaps requests: the next read waits for the slow one', async () => {
    let answer: (response: Response) => void = () => undefined;
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockImplementation(
      () =>
        new Promise<Response>((resolve) => {
          answer = resolve;
        }),
    );
    renderHook(() => useDatasetStatus(ID, true));

    await wait(POLL_INTERVAL_MS * 10);
    expect(fetchMock).toHaveBeenCalledTimes(1);

    await act(async () => {
      answer(json(VALIDATING));
      await vi.advanceTimersByTimeAsync(0);
    });
    await wait(POLL_INTERVAL_MS);
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });

  it('UI-01: stops on unmount, aborting the request in flight and clearing the timer', async () => {
    const fetchMock = serve(VALIDATING);
    const { unmount } = renderHook(() => useDatasetStatus(ID));
    await flush();
    await wait(POLL_INTERVAL_MS);
    expect(fetchMock).toHaveBeenCalledTimes(2);
    const signal = fetchMock.mock.calls[1]?.[1]?.signal;

    unmount();
    await wait(POLL_INTERVAL_MS * 10);

    expect(signal?.aborted).toBe(true);
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });

  it('UI-01: switching datasets stops polling the old one', async () => {
    const fetchMock = serve(VALIDATING);
    const other = '11111111-2222-3333-4444-555555555555';
    const { rerender, result } = renderHook(({ id }) => useDatasetStatus(id), { initialProps: { id: ID } });
    await flush();

    rerender({ id: other });
    expect(result.current.status).toBeNull();
    await flush();
    await wait(POLL_INTERVAL_MS * 3);

    const urls = fetchMock.mock.calls.map(([url]) => urlOf(url));
    expect(urls.filter((url) => url.includes(ID))).toHaveLength(1);
    expect(urls.filter((url) => url.includes(other)).length).toBeGreaterThan(1);
  });

  it('reports a failed read as unavailable and keeps the last status the server gave', async () => {
    vi.spyOn(globalThis, 'fetch')
      .mockResolvedValueOnce(json(VALIDATING))
      .mockRejectedValueOnce(new TypeError('Failed to fetch'))
      .mockResolvedValue(json(COMPLETED));
    const { result } = renderHook(() => useDatasetStatus(ID));

    await flush();
    await wait(POLL_INTERVAL_MS);
    expect(result.current.unavailable).toBe(true);
    expect(result.current.status).toEqual(VALIDATING);

    await wait(POLL_INTERVAL_MS);
    expect(result.current.unavailable).toBe(false);
    expect(result.current.status).toEqual(COMPLETED);
  });
});

describe('useDatasetStatus version', () => {
  beforeEach(() => {
    vi.useFakeTimers();
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it('reads again when the version changes, for example after the page finished an upload', async () => {
    const INITIALIZED: StatusResponse = { ...STAGED, uploadState: 'INITIALIZED', currentStep: 'Waiting for upload' };
    const fetchMock = serve(INITIALIZED, STAGED);
    const { result, rerender } = renderHook(({ version }) => useDatasetStatus(ID, false, version), {
      initialProps: { version: '1' },
    });
    await flush();
    expect(result.current.status).toEqual(INITIALIZED);
    expect(result.current.polling).toBe(false);

    rerender({ version: '2' });
    await flush();

    expect(result.current.status).toEqual(STAGED);
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });
});
