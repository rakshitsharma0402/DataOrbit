import {
  DISPOSITIONS,
  JOB_STATES,
  STORAGE_TIERS,
  UPLOAD_STATES,
  type DatasetResponse,
  type ErrorEnvelope,
  type EventResponse,
  type ExecuteResponse,
  type InitializeResponse,
  type JobResponse,
  type PageResponse,
  type StatusResponse,
  type VersionResponse,
} from '../types/api.ts';
import {
  isNullableNumber,
  isNullableOneOf,
  isNullableString,
  isNumber,
  isObject,
  isOneOf,
  isString,
} from './validate.ts';

/** Backend origin. The backend accepts this page only from its configured frontend origin (CORS). */
export const API_BASE_URL: string = import.meta.env.VITE_API_BASE_URL ?? 'http://127.0.0.1:8080';

/**
 * The backend answered, but with an error or with something the contract does not promise.
 *
 * `code` is the stable error code from the envelope (for example `PROCESSING_CONFLICT`), or null
 * when the body was not an envelope. `message` is the backend's safe message when there was one.
 */
export class ApiError extends Error {
  readonly status: number;
  readonly code: string | null;

  constructor(status: number, message: string, code: string | null = null) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.code = code;
  }
}

/** Whether a failure is a network-level one: no answer at all, so the server's state is unknown. */
export function isNetworkFailure(error: unknown): boolean {
  return error instanceof TypeError;
}

type Check<T> = (value: unknown) => value is T;

async function request<T>(method: string, path: string, check: Check<T>, signal?: AbortSignal, body?: unknown): Promise<T> {
  const init: RequestInit = {
    method,
    headers: body === undefined ? { Accept: 'application/json' } : { Accept: 'application/json', 'Content-Type': 'application/json' },
    ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    ...(signal ? { signal } : {}),
  };
  const response = await fetch(`${API_BASE_URL}${path}`, init);
  if (!response.ok) {
    throw await errorFrom(response);
  }
  const parsed: unknown = await response.json();
  if (!check(parsed)) {
    throw new ApiError(response.status, `Backend returned an unexpected response for ${path}`);
  }
  return parsed;
}

/** Turns a non-2xx response into an ApiError, keeping the envelope's code and safe message. */
export async function errorFrom(response: Response): Promise<ApiError> {
  let body: unknown = null;
  try {
    body = await response.json();
  } catch {
    // Not JSON: report the status alone.
  }
  if (isErrorEnvelope(body)) {
    return new ApiError(response.status, body.message, body.code);
  }
  return new ApiError(response.status, `Backend returned HTTP ${String(response.status)}`);
}

export function isErrorEnvelope(value: unknown): value is ErrorEnvelope {
  return isObject(value) && isString(value.code) && isString(value.message) && isNullableString(value.datasetId ?? null);
}

const id = encodeURIComponent;

/** GET /api/v1/version. */
export function getVersion(signal?: AbortSignal): Promise<VersionResponse> {
  return request('GET', '/api/v1/version', isVersionResponse, signal);
}

/** POST /api/v1/uploads/initialize: creates the dataset and returns its UUID. */
export function initializeUpload(
  originalFilename: string,
  declaredSizeBytes: number,
  signal?: AbortSignal,
): Promise<InitializeResponse> {
  return request('POST', '/api/v1/uploads/initialize', isInitializeResponse, signal, { originalFilename, declaredSizeBytes });
}

/** POST /api/v1/datasets/{id}/execute: runs processing synchronously; answers with the job's final state. */
export function executeDataset(datasetId: string, signal?: AbortSignal): Promise<ExecuteResponse> {
  return request('POST', `/api/v1/datasets/${id(datasetId)}/execute`, isExecuteResponse, signal);
}

/** POST /api/v1/datasets/{id}/retry: a controlled retry after a FAILED job. */
export function retryDataset(datasetId: string, signal?: AbortSignal): Promise<ExecuteResponse> {
  return request('POST', `/api/v1/datasets/${id(datasetId)}/retry`, isExecuteResponse, signal);
}

/** GET /api/v1/datasets/{id}/status. */
export function getStatus(datasetId: string, signal?: AbortSignal): Promise<StatusResponse> {
  return request('GET', `/api/v1/datasets/${id(datasetId)}/status`, isStatusResponse, signal);
}

/** GET /api/v1/datasets/{id}. */
export function getDataset(datasetId: string, signal?: AbortSignal): Promise<DatasetResponse> {
  return request('GET', `/api/v1/datasets/${id(datasetId)}`, isDatasetResponse, signal);
}

/** GET /api/v1/datasets: the inventory, newest first. */
export function listDatasets(page: number, size: number, signal?: AbortSignal): Promise<PageResponse<DatasetResponse>> {
  return request('GET', `/api/v1/datasets?page=${String(page)}&size=${String(size)}`, isPageOf(isDatasetResponse), signal);
}

/** GET /api/v1/datasets/{id}/jobs. */
export function listJobs(datasetId: string, page: number, size: number, signal?: AbortSignal): Promise<PageResponse<JobResponse>> {
  return request(
    'GET',
    `/api/v1/datasets/${id(datasetId)}/jobs?page=${String(page)}&size=${String(size)}`,
    isPageOf(isJobResponse),
    signal,
  );
}

/** GET /api/v1/datasets/{id}/events. */
export function listEvents(
  datasetId: string,
  page: number,
  size: number,
  signal?: AbortSignal,
): Promise<PageResponse<EventResponse>> {
  return request(
    'GET',
    `/api/v1/datasets/${id(datasetId)}/events?page=${String(page)}&size=${String(size)}`,
    isPageOf(isEventResponse),
    signal,
  );
}

/** The download URL of a STORED dataset; the browser streams it as an attachment. */
export function downloadUrl(datasetId: string): string {
  return `${API_BASE_URL}/api/v1/datasets/${id(datasetId)}/download`;
}

// --- shape checks ------------------------------------------------------------------------------

const isUploadState = isOneOf(UPLOAD_STATES);
const isJobState = isOneOf(JOB_STATES);
const isNullableJobState = isNullableOneOf(JOB_STATES);
const isDisposition = isOneOf(DISPOSITIONS);
const isNullableTier = isNullableOneOf(STORAGE_TIERS);

function isVersionResponse(v: unknown): v is VersionResponse {
  return isObject(v) && isString(v.name) && isString(v.version);
}

function isInitializeResponse(v: unknown): v is InitializeResponse {
  return isObject(v) && isString(v.datasetId);
}

function isExecuteResponse(v: unknown): v is ExecuteResponse {
  return isObject(v) && isString(v.jobId) && isString(v.datasetId) && isJobState(v.state);
}

export function isStatusResponse(v: unknown): v is StatusResponse {
  return (
    isObject(v) &&
    isString(v.datasetId) &&
    isUploadState(v.uploadState) &&
    isDisposition(v.disposition) &&
    isNullableString(v.jobId) &&
    isNullableJobState(v.jobState) &&
    isNullableTier(v.storageTier) &&
    isNullableString(v.currentStep) &&
    isNullableString(v.lastError) &&
    typeof v.cleanupPending === 'boolean'
  );
}

function isDatasetResponse(v: unknown): v is DatasetResponse {
  return (
    isObject(v) &&
    isString(v.datasetId) &&
    isString(v.originalFilename) &&
    isNullableString(v.safeFilename) &&
    isNumber(v.declaredSizeBytes) &&
    isNullableNumber(v.sizeBytes) &&
    isNullableString(v.sha256Checksum) &&
    isUploadState(v.uploadState) &&
    isDisposition(v.disposition) &&
    isNullableTier(v.storageTier) &&
    isNullableString(v.quarantineExpiresAt) &&
    isString(v.createdAt) &&
    isString(v.updatedAt)
  );
}

function isJobResponse(v: unknown): v is JobResponse {
  return (
    isObject(v) &&
    isString(v.jobId) &&
    isString(v.datasetId) &&
    isJobState(v.state) &&
    isNullableTier(v.storageTier) &&
    isNullableNumber(v.classifiedSizeBytes) &&
    isNullableString(v.policyId) &&
    isNullableString(v.diagnostic) &&
    isString(v.createdAt) &&
    isString(v.updatedAt) &&
    isNullableString(v.finishedAt)
  );
}

function isEventResponse(v: unknown): v is EventResponse {
  return (
    isObject(v) &&
    isString(v.eventId) &&
    isNumber(v.sequence) &&
    isNullableString(v.jobId) &&
    isString(v.type) &&
    isString(v.occurredAt) &&
    (v.payload === null || isObject(v.payload))
  );
}

function isPageOf<T>(item: Check<T>): Check<PageResponse<T>> {
  return (v: unknown): v is PageResponse<T> =>
    isObject(v) &&
    Array.isArray(v.items) &&
    (v.items as unknown[]).every((entry) => item(entry)) &&
    isNumber(v.page) &&
    isNumber(v.size) &&
    isNumber(v.totalItems) &&
    isNumber(v.totalPages);
}

