import { describe, expect, it, vi } from 'vitest';

import { FakeXhr } from '../test/fakeXhr.ts';
import { ApiError } from './client.ts';
import { UploadCancelledError, UploadNetworkError, uploadContent } from './upload.ts';

const ID = '6e0c9db2-39f9-4acd-86d6-3ce521c29af0';
const STAGED = { datasetId: ID, safeFilename: 'sales.csv', sizeBytes: 10, sha256Checksum: 'ab'.repeat(32) };

function start() {
  const xhr = new FakeXhr();
  const progress = vi.fn();
  const file = new Blob(['id,name\n1,a\n'], { type: 'text/csv' });
  const handle = uploadContent(ID, file, progress, () => xhr.asXhr());
  return { xhr, progress, file, handle };
}

describe('uploadContent', () => {
  it('streams the file as raw text/csv to the content endpoint', async () => {
    const { xhr, file, handle } = start();

    expect(xhr.method).toBe('PUT');
    expect(xhr.url).toBe(`http://127.0.0.1:8080/api/v1/uploads/${ID}/content`);
    expect(xhr.headers['Content-Type']).toBe('text/csv');
    expect(xhr.body).toBe(file);

    xhr.respond(200, STAGED);
    await expect(handle.result).resolves.toEqual(STAGED);
  });

  it('reports only the bytes the browser measured, and nothing it could not measure', async () => {
    const { xhr, progress, handle } = start();

    xhr.progress(4, 10);
    xhr.progress(10, 10);
    xhr.progress(3, 0, false);
    xhr.respond(200, STAGED);
    await handle.result;

    expect(progress.mock.calls).toEqual([[{ sentBytes: 4, totalBytes: 10 }], [{ sentBytes: 10, totalBytes: 10 }]]);
  });

  it('keeps the error code and safe message of a refused upload', async () => {
    const { xhr, handle } = start();

    xhr.respond(413, { code: 'UPLOAD_TOO_LARGE', message: 'The file is larger than the upload limit.', datasetId: ID });

    await expect(handle.result).rejects.toMatchObject({
      status: 413,
      code: 'UPLOAD_TOO_LARGE',
      message: 'The file is larger than the upload limit.',
    });
    await expect(handle.result).rejects.toBeInstanceOf(ApiError);
  });

  it('never treats a 200 without the staged facts as staged', async () => {
    const { xhr, handle } = start();

    xhr.respond(200, { datasetId: ID });

    await expect(handle.result).rejects.toBeInstanceOf(ApiError);
  });

  it('distinguishes a network failure from a cancel', async () => {
    const lost = start();
    lost.xhr.fail();
    await expect(lost.handle.result).rejects.toBeInstanceOf(UploadNetworkError);

    const cancelled = start();
    cancelled.handle.cancel();
    expect(cancelled.xhr.aborted).toBe(true);
    await expect(cancelled.handle.result).rejects.toBeInstanceOf(UploadCancelledError);
  });
});
