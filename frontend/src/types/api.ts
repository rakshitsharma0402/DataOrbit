/**
 * DTOs of the DataOrbit REST API (handbook chapter 15), exactly as the backend sends them.
 *
 * Nullable fields stay nullable: a storage tier is null while validation runs or when a dataset is
 * quarantined, and the UI must never fill such a gap with a guess (handbook chapter 16).
 */

/** Response body of GET /api/v1/version. */
export interface VersionResponse {
  readonly name: string;
  readonly version: string;
}

export type UploadState = 'INITIALIZED' | 'UPLOADING' | 'STAGED' | 'RECOVERY_REQUIRED';
export type JobState =
  | 'PENDING'
  | 'VALIDATING'
  | 'CLASSIFYING'
  | 'STORING'
  | 'QUARANTINING'
  | 'COMPLETED'
  | 'FAILED';
export type Disposition = 'NONE' | 'STORED' | 'QUARANTINED' | 'EXPIRED';
export type StorageTier = 'HOT' | 'WARM' | 'COLD';

export const UPLOAD_STATES: readonly UploadState[] = ['INITIALIZED', 'UPLOADING', 'STAGED', 'RECOVERY_REQUIRED'];
export const JOB_STATES: readonly JobState[] = [
  'PENDING',
  'VALIDATING',
  'CLASSIFYING',
  'STORING',
  'QUARANTINING',
  'COMPLETED',
  'FAILED',
];
export const DISPOSITIONS: readonly Disposition[] = ['NONE', 'STORED', 'QUARANTINED', 'EXPIRED'];
export const STORAGE_TIERS: readonly StorageTier[] = ['HOT', 'WARM', 'COLD'];

/** Job states in which processing is still running. */
export const ACTIVE_JOB_STATES: readonly JobState[] = ['PENDING', 'VALIDATING', 'CLASSIFYING', 'STORING', 'QUARANTINING'];

/** POST /api/v1/uploads/initialize → 201. */
export interface InitializeResponse {
  readonly datasetId: string;
}

/** PUT /api/v1/uploads/{id}/content → 200, once the bytes are durably staged. */
export interface UploadResponse {
  readonly datasetId: string;
  readonly safeFilename: string;
  readonly sizeBytes: number;
  readonly sha256Checksum: string;
}

/** POST /api/v1/datasets/{id}/execute and /retry → 200 with the job's final state. */
export interface ExecuteResponse {
  readonly jobId: string;
  readonly datasetId: string;
  readonly state: JobState;
}

/** GET /api/v1/datasets/{id}/status: the current committed state. */
export interface StatusResponse {
  readonly datasetId: string;
  readonly uploadState: UploadState;
  readonly disposition: Disposition;
  readonly jobId: string | null;
  readonly jobState: JobState | null;
  readonly storageTier: StorageTier | null;
  /** The current job's step as text; null until a job exists. */
  readonly currentStep: string | null;
  readonly lastError: string | null;
  readonly cleanupPending: boolean;
}

/** A dataset in GET /api/v1/datasets and GET /api/v1/datasets/{id}. */
export interface DatasetResponse {
  readonly datasetId: string;
  readonly originalFilename: string;
  readonly safeFilename: string | null;
  readonly declaredSizeBytes: number;
  readonly sizeBytes: number | null;
  readonly sha256Checksum: string | null;
  readonly uploadState: UploadState;
  readonly disposition: Disposition;
  readonly storageTier: StorageTier | null;
  readonly quarantineExpiresAt: string | null;
  readonly createdAt: string;
  readonly updatedAt: string;
}

/** One processing attempt in GET /api/v1/datasets/{id}/jobs. */
export interface JobResponse {
  readonly jobId: string;
  readonly datasetId: string;
  readonly state: JobState;
  readonly storageTier: StorageTier | null;
  readonly classifiedSizeBytes: number | null;
  readonly policyId: string | null;
  readonly diagnostic: string | null;
  readonly createdAt: string;
  readonly updatedAt: string;
  readonly finishedAt: string | null;
}

/** One event in GET /api/v1/datasets/{id}/events. The payload is a small, safe JSON object. */
export interface EventResponse {
  readonly eventId: string;
  readonly sequence: number;
  readonly jobId: string | null;
  readonly type: string;
  readonly occurredAt: string;
  readonly payload: Readonly<Record<string, unknown>> | null;
}

/** A page of items with explicit metadata. */
export interface PageResponse<T> {
  readonly items: readonly T[];
  readonly page: number;
  readonly size: number;
  readonly totalItems: number;
  readonly totalPages: number;
}

/** The stable error envelope every failed request carries. */
export interface ErrorEnvelope {
  readonly code: string;
  readonly message: string;
  readonly datasetId: string | null;
}
