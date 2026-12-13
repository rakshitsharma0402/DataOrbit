/**
 * The /api/v2 shapes the web application uses. They mirror the schemas of the committed OpenAPI
 * document (docs/api/openapi-v2.json); `types.test.ts` fails when a schema gains, loses or renames a
 * field, so the frontend cannot drift from the backend unnoticed (specification 05, section 7).
 */
export type Role = 'ADMINISTRATOR' | 'MEMBER' | 'VIEWER';

export const roles: readonly Role[] = ['ADMINISTRATOR', 'MEMBER', 'VIEWER'];

export interface Account {
  accountId: string;
  username: string;
  displayName: string;
  platformAdmin: boolean;
  active: boolean;
  createdAt: string;
}

export interface Workspace {
  workspaceId: string;
  slug: string;
  name: string;
  isDefault: boolean;
  role: Role;
}

export interface Session {
  account: Account;
  workspaces: Workspace[];
  csrfToken: string;
  expiresAt: string;
}

export interface Member {
  accountId: string;
  username: string;
  displayName: string;
  role: Role;
  active: boolean;
}

export interface PageMetadata {
  number: number;
  size: number;
  totalItems: number;
  totalPages: number;
}

export interface PageBody<T> {
  items: T[];
  page: PageMetadata;
}

export interface ListBody<T> {
  items: T[];
}

export interface FieldError {
  field: string;
  code: string;
  message: string;
}

export interface Problem {
  type: string;
  title: string;
  status: number;
  code: string;
  detail?: string | null;
  correlationId?: string | null;
  fieldErrors?: FieldError[];
  resource?: { type: string; id: string } | null;
}

/** The envelope of a committed event (specification 05, section 5.2). */
export interface EventEnvelope {
  eventId: string;
  type: string;
  sequence: number;
  occurredAt: string;
  workspaceId: string | null;
  correlationId: string;
  subject: { type: string; id: string } | null;
  data: Record<string, unknown>;
}

export type AssetState = 'ACTIVE' | 'DELETED';
export type VersionState = 'AVAILABLE' | 'DELETED' | 'PURGED';
export type StorageTier = 'HOT' | 'WARM' | 'COLD';
export type FieldType =
  | 'BOOLEAN'
  | 'INTEGER'
  | 'NUMBER'
  | 'DATE'
  | 'TIMESTAMP'
  | 'STRING'
  | 'BINARY'
  | 'OBJECT'
  | 'ARRAY'
  | 'UNKNOWN';

/** The formats a version can be uploaded in (specification 05). */
export const formatIds = ['csv', 'json', 'jsonl', 'parquet'] as const;
export type FormatId = (typeof formatIds)[number];

export interface Asset {
  assetId: string;
  name: string;
  description: string | null;
  type: 'DATASET';
  ownerAccountId: string | null;
  tags: string[];
  state: AssetState;
  availableVersions: number;
  latestVersionNumber: number | null;
  createdAt: string;
  updatedAt: string;
  deletedAt: string | null;
  etag: string;
}

export interface AssetVersion {
  versionId: string;
  assetId: string;
  versionNumber: number;
  formatId: string;
  formatOptions: Record<string, string>;
  schemaId: string | null;
  sizeBytes: number;
  sha256: string;
  tier: StorageTier;
  policyId: string;
  policyRevision: number;
  sourceJobId: string | null;
  state: VersionState;
  createdAt: string;
  createdBy: string | null;
  deletedAt: string | null;
  deletedBy: string | null;
  purgeAfter: string | null;
  purgedAt: string | null;
}

export interface CreateAssetRequest {
  name: string;
  description?: string | null;
  type?: 'DATASET';
  ownerAccountId?: string | null;
  tags?: string[];
}

export interface UpdateAssetRequest {
  name?: string;
  description?: string | null;
  ownerAccountId?: string | null;
  tags?: string[];
}

export interface Deletion {
  deletedVersions: number;
  purgeAfter: string;
}

export interface SchemaFieldBody {
  name: string;
  type: FieldType;
  nullable: boolean;
}

export interface RetypedField {
  name: string;
  from: FieldType;
  to: FieldType;
}

export interface NullabilityChange {
  name: string;
  from: boolean;
  to: boolean;
}

export interface SchemaChangeBody {
  fromVersionNumber: number;
  added: SchemaFieldBody[];
  removed: SchemaFieldBody[];
  retyped: RetypedField[];
  nullability: NullabilityChange[];
}

export interface VersionSchema {
  schemaId: string;
  formatId: string;
  fingerprint: string;
  fields: SchemaFieldBody[];
  change: SchemaChangeBody | null;
}

export type UploadState = 'INITIALIZED' | 'UPLOADING' | 'STAGED' | 'RECOVERY_REQUIRED';
export type Disposition = 'NONE' | 'REGISTERED' | 'QUARANTINED' | 'EXPIRED';
export type JobState = 'QUEUED' | 'RUNNING' | 'RETRY_PENDING' | 'RECOVERY_REQUIRED' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED';

export interface ContentIssue {
  code: string;
  severity: 'ERROR' | 'WARNING';
  message: string;
  lineNumber: number | null;
}

export interface IngestionRequest {
  requestId: string;
  connectorId: string;
  assetId: string;
  newAsset: boolean;
  targetAssetName: string | null;
  originalFilename: string | null;
  declaredSizeBytes: number | null;
  formatId: string;
  formatOptions: Record<string, string>;
  uploadState: UploadState;
  sizeBytes: number | null;
  sha256: string | null;
  disposition: Disposition;
  jobId: string | null;
  jobState: JobState | null;
  resultVersionId: string | null;
  quarantineExpiresAt: string | null;
  issues: ContentIssue[];
  issuesTruncated: boolean;
  createdAt: string;
  updatedAt: string;
}

export interface CreateIngestionRequest {
  connectorId: string;
  targetAssetId?: string | null;
  targetAssetName?: string | null;
  originalFilename?: string | null;
  declaredSizeBytes?: number | null;
  formatId?: string | null;
  formatOptions?: Record<string, string> | null;
}

export type JobKind = 'INGESTION' | 'PIPELINE_RUN' | 'EXPORT';

export interface Job {
  jobId: string;
  kind: JobKind;
  subjectId: string;
  state: JobState;
  step: string | null;
  attemptCount: number;
  maxAttempts: number;
  cancelRequested: boolean;
  failureCode: string | null;
  safeDiagnostic: string | null;
  nextAttemptAt: string | null;
  createdAt: string;
  createdBy: string | null;
  updatedAt: string;
  finishedAt: string | null;
}

export type RuleType = 'NOT_NULL' | 'UNIQUE' | 'RANGE' | 'PATTERN' | 'ALLOWED_VALUES' | 'ROW_COUNT';
export const ruleTypes: readonly RuleType[] = ['NOT_NULL', 'UNIQUE', 'RANGE', 'PATTERN', 'ALLOWED_VALUES', 'ROW_COUNT'];
export type RuleSeverity = 'ERROR' | 'WARNING';
export type QualityOutcome = 'PASSED' | 'FAILED' | 'ERROR';

export interface QualityRule {
  ruleId?: string | null;
  type: RuleType;
  column?: string | null;
  min?: number | null;
  max?: number | null;
  pattern?: string | null;
  values?: string[] | null;
  severity?: RuleSeverity | null;
}

export interface QualityRules {
  ruleSetId: string | null;
  revision: number;
  rules: QualityRule[];
  createdAt: string | null;
}

export interface QualityRuleResult {
  rule: QualityRule;
  status: QualityOutcome;
  failingCount: number;
  metrics: Record<string, unknown>;
  failingLines: number[];
}

export interface QualityReport {
  reportId: string;
  versionId: string;
  ruleSetId: string | null;
  ruleSetRevision: number | null;
  jobId: string | null;
  outcome: QualityOutcome;
  results: QualityRuleResult[];
  evaluatedAt: string;
}

export interface ProfileColumn {
  name: string;
  emptyCount: number;
  numeric: boolean;
  minimum: string | null;
  maximum: string | null;
}

export interface VersionProfile {
  versionId: string;
  rowCount: number;
  columns: ProfileColumn[];
  profiledAt: string;
}

export type TaskState = 'PENDING' | 'RUNNING' | 'RETRY_PENDING' | 'BLOCKED' | 'COMPLETED' | 'CLOSED';

export interface MaintenanceTask {
  taskId: string;
  type: 'STAGING_CLEANUP' | 'QUARANTINE_EXPIRY' | 'VERSION_PURGE';
  subjectId: string;
  state: TaskState;
  dueAt: string;
  attemptCount: number;
  lastError: string | null;
  updatedAt: string;
}

/** A measured progress notification of a running job (specification 05, section 6). Never stored. */
export interface JobProgress {
  workspaceId: string;
  jobId: string;
  step: string;
  percent?: number;
}

/** The fields of each OpenAPI schema mirrored above (checked by `types.test.ts`). */
export const mirroredSchemas: Readonly<Record<string, readonly string[]>> = {
  Account: ['accountId', 'username', 'displayName', 'platformAdmin', 'active', 'createdAt'],
  Workspace: ['workspaceId', 'slug', 'name', 'isDefault', 'role'],
  Session: ['account', 'workspaces', 'csrfToken', 'expiresAt'],
  Member: ['accountId', 'username', 'displayName', 'role', 'active'],
  Metadata: ['number', 'size', 'totalItems', 'totalPages'],
  Problem: ['type', 'title', 'status', 'code', 'detail', 'correlationId', 'fieldErrors', 'resource'],
  LoginRequest: ['username', 'password'],
  CreateAccountRequest: ['username', 'displayName', 'password', 'platformAdmin'],
  CreateWorkspaceRequest: ['slug', 'name'],
  AddMemberRequest: ['accountId', 'role'],
  ChangeRoleRequest: ['role'],
  PasswordChangeRequest: ['currentPassword', 'newPassword'],
  Asset: ['assetId', 'name', 'description', 'type', 'ownerAccountId', 'tags', 'state', 'availableVersions',
    'latestVersionNumber', 'createdAt', 'updatedAt', 'deletedAt', 'etag'],
  AssetVersion: ['versionId', 'assetId', 'versionNumber', 'formatId', 'formatOptions', 'schemaId', 'sizeBytes', 'sha256',
    'tier', 'policyId', 'policyRevision', 'sourceJobId', 'state', 'createdAt', 'createdBy', 'deletedAt', 'deletedBy',
    'purgeAfter', 'purgedAt'],
  CreateAssetRequest: ['name', 'description', 'type', 'ownerAccountId', 'tags'],
  UpdateAssetRequest: ['name', 'description', 'ownerAccountId', 'tags'],
  Deletion: ['deletedVersions', 'purgeAfter'],
  SchemaFieldBody: ['name', 'type', 'nullable'],
  RetypedField: ['name', 'from', 'to'],
  NullabilityChange: ['name', 'from', 'to'],
  SchemaChangeBody: ['fromVersionNumber', 'added', 'removed', 'retyped', 'nullability'],
  VersionSchema: ['schemaId', 'formatId', 'fingerprint', 'fields', 'change'],
  ContentIssue: ['code', 'severity', 'message', 'lineNumber'],
  IngestionRequest: ['requestId', 'connectorId', 'assetId', 'newAsset', 'targetAssetName', 'originalFilename',
    'declaredSizeBytes', 'formatId', 'formatOptions', 'uploadState', 'sizeBytes', 'sha256', 'disposition', 'jobId',
    'jobState', 'resultVersionId', 'quarantineExpiresAt', 'issues', 'issuesTruncated', 'createdAt', 'updatedAt'],
  CreateIngestionRequest: ['connectorId', 'targetAssetId', 'targetAssetName', 'originalFilename', 'declaredSizeBytes',
    'formatId', 'formatOptions'],
  Job: ['jobId', 'kind', 'subjectId', 'state', 'step', 'attemptCount', 'maxAttempts', 'cancelRequested', 'failureCode',
    'safeDiagnostic', 'nextAttemptAt', 'createdAt', 'createdBy', 'updatedAt', 'finishedAt'],
  QualityRule: ['ruleId', 'type', 'column', 'min', 'max', 'pattern', 'values', 'severity'],
  QualityRules: ['ruleSetId', 'revision', 'rules', 'createdAt'],
  QualityRulesRequest: ['rules'],
  QualityRuleResult: ['rule', 'status', 'failingCount', 'metrics', 'failingLines'],
  QualityReport: ['reportId', 'versionId', 'ruleSetId', 'ruleSetRevision', 'jobId', 'outcome', 'results', 'evaluatedAt'],
  ProfileColumn: ['name', 'emptyCount', 'numeric', 'minimum', 'maximum'],
  VersionProfile: ['versionId', 'rowCount', 'columns', 'profiledAt'],
  MaintenanceTaskBody: ['taskId', 'type', 'subjectId', 'state', 'dueAt', 'attemptCount', 'lastError', 'updatedAt'],
  ReviewRequest: ['action'],
};
