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
};
