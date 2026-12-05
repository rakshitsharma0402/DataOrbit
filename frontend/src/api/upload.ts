import type { UploadResponse } from '../types/api.ts';
import { API_BASE_URL, ApiError, isErrorEnvelope } from './client.ts';
import { isNumber, isObject, isString } from './validate.ts';

/** Bytes the browser has sent so far, as measured by the browser itself. */
export interface TransferProgress {
  readonly sentBytes: number;
  readonly totalBytes: number;
}

/** An upload in flight: its result, and a way to cancel it. */
export interface UploadHandle {
  readonly result: Promise<UploadResponse>;
  cancel(): void;
}

/** The upload was cancelled by the user; the server may still hold a partial attempt. */
export class UploadCancelledError extends Error {
  constructor() {
    super('The upload was cancelled.');
    this.name = 'UploadCancelledError';
  }
}

/** The request got no answer at all: the server's state is unknown, so read Status. */
export class UploadNetworkError extends Error {
  constructor() {
    super('The upload got no answer from the backend.');
    this.name = 'UploadNetworkError';
  }
}

/**
 * PUT /api/v1/uploads/{id}/content, streaming the File as raw `text/csv`.
 *
 * Uses XMLHttpRequest because only its `upload.onprogress` reliably reports bytes sent
 * (handbook chapter 16). Progress comes from those events alone; nothing is estimated or timed.
 * The result resolves only once the server has durably staged the bytes and answered 200.
 */
export function uploadContent(
  datasetId: string,
  file: Blob,
  onProgress: (progress: TransferProgress) => void,
  createRequest: () => XMLHttpRequest = () => new XMLHttpRequest(),
): UploadHandle {
  const xhr = createRequest();
  const result = new Promise<UploadResponse>((resolve, reject) => {
    xhr.open('PUT', `${API_BASE_URL}/api/v1/uploads/${encodeURIComponent(datasetId)}/content`);
    xhr.setRequestHeader('Content-Type', 'text/csv');
    xhr.setRequestHeader('Accept', 'application/json');
    xhr.upload.onprogress = (event: ProgressEvent) => {
      if (event.lengthComputable) {
        onProgress({ sentBytes: event.loaded, totalBytes: event.total });
      }
    };
    xhr.onload = () => {
      const body = parse(xhr.responseText);
      if (xhr.status === 200 && isUploadResponse(body)) {
        resolve(body);
      } else if (isErrorEnvelope(body)) {
        reject(new ApiError(xhr.status, body.message, body.code));
      } else {
        reject(new ApiError(xhr.status, `Backend returned HTTP ${String(xhr.status)}`));
      }
    };
    xhr.onerror = () => {
      reject(new UploadNetworkError());
    };
    xhr.onabort = () => {
      reject(new UploadCancelledError());
    };
    xhr.send(file);
  });
  return {
    result,
    cancel: () => {
      xhr.abort();
    },
  };
}

function parse(text: string): unknown {
  try {
    return JSON.parse(text) as unknown;
  } catch {
    return null;
  }
}

function isUploadResponse(v: unknown): v is UploadResponse {
  return isObject(v) && isString(v.datasetId) && isString(v.safeFilename) && isNumber(v.sizeBytes) && isString(v.sha256Checksum);
}
