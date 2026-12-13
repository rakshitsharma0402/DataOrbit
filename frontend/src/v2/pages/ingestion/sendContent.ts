import { ApiClient, ApiError } from '../../api/client.ts';
import type { IngestionRequest, Job } from '../../api/types.ts';
import { ingestionApi } from './ingestionFormat.ts';

/** What became of sending a file and submitting it. */
export type SendResult =
  | { kind: 'submitted'; request: IngestionRequest; job: Job | null }
  | { kind: 'checked'; request: IngestionRequest; lost: boolean }
  | { kind: 'failed'; error: unknown };

/**
 * Sends the file of a request with measured browser progress, then submits it. A lost response is
 * uncertain, never a failure: the request's status is read instead, and the flow continues from
 * what the server says (specification 05; specification 09, principle 5). Nothing is sent twice.
 */
export async function sendAndSubmit(api: ApiClient, workspaceId: string, requestId: string, file: Blob,
  onProgress: (percent: number) => void, onSubmitting: () => void): Promise<SendResult> {
  const path = ingestionApi.request(workspaceId, requestId);
  let staged: IngestionRequest;
  try {
    staged = await api.putBytes<IngestionRequest>(`${path}/content`, file, {}, onProgress);
  } catch (error) {
    if (!(error instanceof ApiError && error.status === 0)) {
      return { kind: 'failed', error };
    }
    const checked = await check(api, path);
    if (checked === null || checked.uploadState !== 'STAGED') {
      return checked === null ? { kind: 'failed', error } : { kind: 'checked', request: checked, lost: true };
    }
    staged = checked;
  }
  onSubmitting();
  return submit(api, workspaceId, staged);
}

/** Submits a staged request; after a lost response the request's status says whether a job exists. */
export async function submit(api: ApiClient, workspaceId: string, request: IngestionRequest): Promise<SendResult> {
  const path = ingestionApi.request(workspaceId, request.requestId);
  try {
    const job = await api.post<Job>(`${path}/submit`);
    return { kind: 'submitted', request: { ...request, jobId: job.jobId, jobState: job.state }, job };
  } catch (error) {
    if (!(error instanceof ApiError && error.status === 0)) {
      return { kind: 'failed', error };
    }
    const checked = await check(api, path);
    return checked === null ? { kind: 'failed', error } : { kind: 'checked', request: checked, lost: true };
  }
}

async function check(api: ApiClient, path: string): Promise<IngestionRequest | null> {
  try {
    return await api.get<IngestionRequest>(path);
  } catch {
    return null;
  }
}
