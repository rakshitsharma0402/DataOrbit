import { describe, expect, it, vi } from 'vitest';

import {
  API_BASE_URL,
  ApiError,
  downloadUrl,
  executeDataset,
  getStatus,
  getVersion,
  initializeUpload,
  listJobs,
  retryDataset,
} from './client.ts';

function respond(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

describe('getVersion', () => {
  it('calls the version endpoint on the loopback backend by default', async () => {
    const fetchMock = vi
      .spyOn(globalThis, 'fetch')
      .mockResolvedValue(respond(200, { name: 'DataOrbit', version: '0.1.0-SNAPSHOT' }));

    await expect(getVersion()).resolves.toEqual({ name: 'DataOrbit', version: '0.1.0-SNAPSHOT' });

    expect(API_BASE_URL).toBe('http://127.0.0.1:8080');
    expect(fetchMock).toHaveBeenCalledWith(
      'http://127.0.0.1:8080/api/v1/version',
      expect.objectContaining({ headers: { Accept: 'application/json' } }),
    );
  });

  it('rejects a non-2xx response with its status', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(respond(503, { code: 'UNAVAILABLE' }));

    await expect(getVersion()).rejects.toEqual(new ApiError(503, 'Backend returned HTTP 503'));
  });

  it('rejects a body that does not match the contract', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(respond(200, { name: 'DataOrbit', version: 1 }));

    await expect(getVersion()).rejects.toBeInstanceOf(ApiError);
  });

  it('lets a network failure through unchanged', async () => {
    const failure = new TypeError('Failed to fetch');
    vi.spyOn(globalThis, 'fetch').mockRejectedValue(failure);

    await expect(getVersion()).rejects.toBe(failure);
  });
});

describe('API calls', () => {
  const ID = '6e0c9db2-39f9-4acd-86d6-3ce521c29af0';
  const STATUS = {
    datasetId: ID,
    uploadState: 'STAGED',
    disposition: 'NONE',
    jobId: null,
    jobState: null,
    storageTier: null,
    currentStep: 'Ready to process',
    lastError: null,
    cleanupPending: false,
  };

  it('initializes an upload with the file name and declared size', async () => {
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockResolvedValue(respond(201, { datasetId: ID }));

    await expect(initializeUpload('sales.csv', 42)).resolves.toEqual({ datasetId: ID });

    expect(fetchMock).toHaveBeenCalledWith(
      'http://127.0.0.1:8080/api/v1/uploads/initialize',
      expect.objectContaining({ method: 'POST', body: JSON.stringify({ originalFilename: 'sales.csv', declaredSizeBytes: 42 }) }),
    );
  });

  it('reads a status with its nullable fields preserved', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(respond(200, STATUS));

    await expect(getStatus(ID)).resolves.toEqual(STATUS);
  });

  it('rejects a status with an unknown state', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(respond(200, { ...STATUS, jobState: 'RUNNING' }));

    await expect(getStatus(ID)).rejects.toBeInstanceOf(ApiError);
  });

  it('turns the error envelope into an ApiError with its code', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValue(
      respond(409, { code: 'PROCESSING_CONFLICT', message: 'The dataset cannot be processed now.', datasetId: ID }),
    );

    await expect(executeDataset(ID)).rejects.toMatchObject({
      status: 409,
      code: 'PROCESSING_CONFLICT',
      message: 'The dataset cannot be processed now.',
    });
  });

  it('posts execute and retry to their endpoints', async () => {
    const answer = { jobId: 'j', datasetId: ID, state: 'COMPLETED' };
    const fetchMock = vi
      .spyOn(globalThis, 'fetch')
      .mockResolvedValueOnce(respond(200, answer))
      .mockResolvedValueOnce(respond(200, answer));

    await expect(executeDataset(ID)).resolves.toEqual(answer);
    await expect(retryDataset(ID)).resolves.toEqual(answer);

    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
      `http://127.0.0.1:8080/api/v1/datasets/${ID}/execute`,
      `http://127.0.0.1:8080/api/v1/datasets/${ID}/retry`,
    ]);
  });

  it('checks every item of a page', async () => {
    const job = {
      jobId: 'j',
      datasetId: ID,
      state: 'FAILED',
      storageTier: null,
      classifiedSizeBytes: null,
      policyId: null,
      diagnostic: 'The staged file could not be read for validation.',
      createdAt: '2026-12-05T10:00:00Z',
      updatedAt: '2026-12-05T10:00:01Z',
      finishedAt: '2026-12-05T10:00:01Z',
    };
    const page = { items: [job], page: 0, size: 20, totalItems: 1, totalPages: 1 };
    vi.spyOn(globalThis, 'fetch')
      .mockResolvedValueOnce(respond(200, page))
      .mockResolvedValueOnce(respond(200, { ...page, items: [{ ...job, state: 'DONE' }] }));

    await expect(listJobs(ID, 0, 20)).resolves.toEqual(page);
    await expect(listJobs(ID, 0, 20)).rejects.toBeInstanceOf(ApiError);
  });

  it('builds the download URL on the backend origin', () => {
    expect(downloadUrl(ID)).toBe(`http://127.0.0.1:8080/api/v1/datasets/${ID}/download`);
  });
});
