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

export type JobKind = 'INGESTION' | 'PIPELINE_RUN' | 'EXPORT' | 'SCHEMA_BACKFILL';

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

export interface Pipeline {
  pipelineId: string;
  name: string;
  description: string | null;
  activeVersionId: string | null;
  activeVersionNumber: number | null;
  latestVersionNumber: number;
  createdAt: string;
  updatedAt: string;
}

export type DefinitionFormat = 'YAML' | 'JSON';

export interface DefinitionError {
  field: string;
  code: string;
  message: string;
}

export interface GraphInput {
  alias: string;
  asset: string;
  version: number | null;
}

export interface GraphOutput {
  alias: string;
  asset: string;
  format: string;
}

export interface GraphNode {
  id: string;
  type: string;
  summary: string;
  output: string | null;
}

export interface GraphEdge {
  from: string;
  to: string;
  data: boolean;
}

/** The read-only graph the server draws from the stored definition, with the plan order of its nodes. */
export interface Graph {
  inputs: GraphInput[];
  outputs: GraphOutput[];
  nodes: GraphNode[];
  edges: GraphEdge[];
  plan: string[];
}

export interface PipelineVersion {
  versionId: string;
  pipelineId: string;
  versionNumber: number;
  sourceFormat: DefinitionFormat;
  source: string;
  canonical: string;
  schemaVersion: number;
  sha256: string;
  validationState: 'VALID' | 'INVALID';
  validationErrors: DefinitionError[];
  graph: Graph | null;
  active: boolean;
  createdBy: string | null;
  createdAt: string;
}

export interface DefinitionRequest {
  format: DefinitionFormat;
  definition: string;
  draft?: boolean;
}

export interface DefinitionCheck {
  valid: boolean;
  name: string | null;
  sha256: string | null;
  errors: DefinitionError[];
  graph: Graph | null;
}

export type StepState = 'PENDING' | 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'SKIPPED' | 'CANCELLED' | 'INTERRUPTED';

export interface RunQualityRule {
  rule: string;
  column: string | null;
  status: string;
  failingCount: number;
  failingLines: number[];
}

export interface RunStep {
  nodeId: string;
  type: string;
  position: number;
  state: StepState;
  attempts: number;
  startedAt: string | null;
  finishedAt: string | null;
  rowCount: number | null;
  outputAlias: string | null;
  outputAssetId: string | null;
  outputVersionId: string | null;
  qualityOutcome: string | null;
  qualityRules: RunQualityRule[];
  failureCode: string | null;
  safeDiagnostic: string | null;
}

export type RunTrigger = 'MANUAL' | 'SCHEDULE';

export interface PipelineRun {
  runId: string;
  pipelineId: string;
  pipelineVersionId: string;
  versionNumber: number;
  state: JobState;
  step: string | null;
  trigger: RunTrigger;
  scheduleId: string | null;
  parameters: Record<string, unknown>;
  inputVersions: Record<string, string>;
  failureCode: string | null;
  safeDiagnostic: string | null;
  createdBy: string | null;
  createdAt: string;
  updatedAt: string;
  finishedAt: string | null;
  steps: RunStep[];
}

export interface RunRequestBody {
  versionNumber?: number | null;
  parameters?: Record<string, unknown>;
}

export type ScheduleState = 'ACTIVE' | 'PAUSED' | 'FINISHED' | 'REPLACED';

export interface PipelineSchedule {
  scheduleId: string;
  type: 'CRON' | 'ONCE';
  cron: string | null;
  timeZone: string | null;
  at: string | null;
  parameters: Record<string, unknown>;
  state: ScheduleState;
  nextFireAt: string | null;
  lastFiredAt: string | null;
  lastOutcome: 'STARTED' | 'NOT_STARTED' | null;
  lastRunId: string | null;
  lastFailureCode: string | null;
}

/** A measured progress notification of a running job (specification 05, section 6). Never stored. */
export interface JobProgress {
  workspaceId: string;
  jobId: string;
  step: string;
  percent?: number;
}

export type LineageDirection = 'UPSTREAM' | 'DOWNSTREAM' | 'BOTH';
export type LineageRelation = 'INGESTED_FROM' | 'DERIVED_FROM';

export interface LineageNode {
  versionId: string;
  assetId: string;
  assetName: string;
  versionNumber: number;
  formatId: FormatId;
  state: VersionState;
  createdAt: string;
}

export interface LineageEdge {
  edgeId: string;
  sourceVersionId: string | null;
  sourceLabel: string | null;
  targetVersionId: string;
  relation: LineageRelation;
  jobId: string;
  pipelineVersionId: string | null;
  nodeId: string | null;
  recordedAt: string;
}

export interface LineageGraphBody {
  rootVersionId: string;
  direction: LineageDirection;
  depth: number;
  truncated: boolean;
  nodes: LineageNode[];
  edges: LineageEdge[];
}

export interface JobLineageBody {
  jobId: string;
  nodes: LineageNode[];
  edges: LineageEdge[];
}

export type ExportDestination = 'FILE';
export type ExportState = 'REQUESTED' | 'COMPLETED' | 'FAILED';

export interface Export {
  exportId: string;
  assetId: string | null;
  assetName: string | null;
  versionId: string;
  versionNumber: number | null;
  destination: ExportDestination;
  filename: string;
  state: ExportState;
  jobId: string;
  jobState: JobState | null;
  sizeBytes: number | null;
  sha256: string | null;
  failureCode: string | null;
  createdBy: string | null;
  createdAt: string;
  finishedAt: string | null;
}

export interface ExportRequest {
  destination: ExportDestination;
}

/** A workspace's overview: totals over all time, outcomes over the last {@code days} days, health. */
export interface Overview {
  asOf: string;
  days: number;
  assets: number;
  availableVersions: number;
  storageBytes: number;
  ingestion: IngestionCounts;
  jobs: JobCounts[];
  quality: QualityCounts;
  health: string;
}

export interface IngestionCounts {
  completed: number;
  quarantined: number;
  failed: number;
}

export interface JobCounts {
  kind: string;
  succeeded: number;
  failed: number;
  recoveryRequired: number;
  cancelled: number;
}

export interface QualityCounts {
  passed: number;
  failed: number;
  error: number;
}

export type AuditActorType = 'ACCOUNT' | 'SYSTEM';

/** One audit record; {@code details} holds the event's identifiers, states and counts, never content. */
export interface AuditRecord {
  sequence: number;
  eventId: string;
  workspaceId: string | null;
  actorType: AuditActorType;
  actorAccountId: string | null;
  action: string;
  resourceType: string | null;
  resourceId: string | null;
  occurredAt: string;
  correlationId: string;
  details: Record<string, unknown>;
}

/** A page of audit records, newest first; {@code nextSequence} follows the log. */
export interface AuditRecordPage {
  items: AuditRecord[];
  page: PageMetadata;
  nextSequence: number;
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
  Pipeline: ['pipelineId', 'name', 'description', 'activeVersionId', 'activeVersionNumber', 'latestVersionNumber',
    'createdAt', 'updatedAt'],
  DefinitionError: ['field', 'code', 'message'],
  GraphInput: ['alias', 'asset', 'version'],
  GraphOutput: ['alias', 'asset', 'format'],
  GraphNode: ['id', 'type', 'summary', 'output'],
  GraphEdge: ['from', 'to', 'data'],
  Graph: ['inputs', 'outputs', 'nodes', 'edges', 'plan'],
  PipelineVersion: ['versionId', 'pipelineId', 'versionNumber', 'sourceFormat', 'source', 'canonical', 'schemaVersion',
    'sha256', 'validationState', 'validationErrors', 'graph', 'active', 'createdBy', 'createdAt'],
  DefinitionRequest: ['format', 'definition', 'draft'],
  DefinitionCheck: ['valid', 'name', 'sha256', 'errors', 'graph'],
  RunQualityRule: ['rule', 'column', 'status', 'failingCount', 'failingLines'],
  RunStep: ['nodeId', 'type', 'position', 'state', 'attempts', 'startedAt', 'finishedAt', 'rowCount', 'outputAlias',
    'outputAssetId', 'outputVersionId', 'qualityOutcome', 'qualityRules', 'failureCode', 'safeDiagnostic'],
  PipelineRun: ['runId', 'pipelineId', 'pipelineVersionId', 'versionNumber', 'state', 'step', 'trigger', 'scheduleId',
    'parameters', 'inputVersions', 'failureCode', 'safeDiagnostic', 'createdBy', 'createdAt', 'updatedAt', 'finishedAt',
    'steps'],
  RunRequestBody: ['versionNumber', 'parameters'],
  PipelineSchedule: ['scheduleId', 'type', 'cron', 'timeZone', 'at', 'parameters', 'state', 'nextFireAt', 'lastFiredAt',
    'lastOutcome', 'lastRunId', 'lastFailureCode'],
  LineageNode: ['versionId', 'assetId', 'assetName', 'versionNumber', 'formatId', 'state', 'createdAt'],
  LineageEdge: ['edgeId', 'sourceVersionId', 'sourceLabel', 'targetVersionId', 'relation', 'jobId', 'pipelineVersionId',
    'nodeId', 'recordedAt'],
  LineageGraphBody: ['rootVersionId', 'direction', 'depth', 'truncated', 'nodes', 'edges'],
  JobLineageBody: ['jobId', 'nodes', 'edges'],
  Export: ['exportId', 'assetId', 'assetName', 'versionId', 'versionNumber', 'destination', 'filename', 'state', 'jobId',
    'jobState', 'sizeBytes', 'sha256', 'failureCode', 'createdBy', 'createdAt', 'finishedAt'],
  ExportRequest: ['destination'],
  AuditRecord: ['sequence', 'eventId', 'workspaceId', 'actorType', 'actorAccountId', 'action', 'resourceType',
    'resourceId', 'occurredAt', 'correlationId', 'details'],
  AuditRecordPage: ['items', 'page', 'nextSequence'],
  Overview: ['asOf', 'days', 'assets', 'availableVersions', 'storageBytes', 'ingestion', 'jobs', 'quality', 'health'],
  IngestionCounts: ['completed', 'quarantined', 'failed'],
  JobCounts: ['kind', 'succeeded', 'failed', 'recoveryRequired', 'cancelled'],
  QualityCounts: ['passed', 'failed', 'error'],
};
