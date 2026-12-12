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
};
