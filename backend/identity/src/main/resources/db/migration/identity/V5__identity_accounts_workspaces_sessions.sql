-- V2 M1 (#97): identity and tenancy tables (specification 03, section 3.1).
-- Accounts and workspaces are never physically deleted, so other domains may reference them.

CREATE TABLE identity_accounts (
    account_id          UUID        PRIMARY KEY,
    username            TEXT        NOT NULL,           -- login name, compared case-insensitively
    display_name        TEXT        NOT NULL,
    password_hash       TEXT        NOT NULL,           -- adaptive hash with its parameters, never the password
    platform_admin      BOOLEAN     NOT NULL DEFAULT FALSE,
    state               TEXT        NOT NULL,           -- ACTIVE | DISABLED
    created_at          TIMESTAMPTZ NOT NULL,
    updated_at          TIMESTAMPTZ NOT NULL,
    CONSTRAINT identity_accounts_state_known CHECK (state IN ('ACTIVE', 'DISABLED')),
    CONSTRAINT identity_accounts_username_length CHECK (char_length(username) BETWEEN 1 AND 64),
    CONSTRAINT identity_accounts_display_name_length CHECK (char_length(display_name) BETWEEN 1 AND 200),
    CONSTRAINT identity_accounts_password_hash_format CHECK (password_hash ~ '^pbkdf2-sha256\$[0-9]+\$[A-Za-z0-9_-]+\$[A-Za-z0-9_-]+$')
);
CREATE UNIQUE INDEX identity_accounts_username_unique ON identity_accounts (lower(username));

CREATE TABLE identity_workspaces (
    workspace_id UUID        PRIMARY KEY,
    slug         TEXT        NOT NULL,                  -- URL-safe, unique
    name         TEXT        NOT NULL,
    is_default   BOOLEAN     NOT NULL DEFAULT FALSE,
    created_at   TIMESTAMPTZ NOT NULL,
    updated_at   TIMESTAMPTZ NOT NULL,
    CONSTRAINT identity_workspaces_slug_format CHECK (slug ~ '^[a-z0-9][a-z0-9-]{0,62}$'),
    CONSTRAINT identity_workspaces_name_length CHECK (char_length(name) BETWEEN 1 AND 200)
);
CREATE UNIQUE INDEX identity_workspaces_slug_unique ON identity_workspaces (slug);
CREATE UNIQUE INDEX identity_workspaces_one_default ON identity_workspaces (is_default) WHERE is_default;

CREATE TABLE identity_memberships (
    workspace_id UUID        NOT NULL REFERENCES identity_workspaces,
    account_id   UUID        NOT NULL REFERENCES identity_accounts,
    role         TEXT        NOT NULL,                  -- ADMINISTRATOR | MEMBER | VIEWER
    created_at   TIMESTAMPTZ NOT NULL,
    updated_at   TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (workspace_id, account_id),
    CONSTRAINT identity_memberships_role_known CHECK (role IN ('ADMINISTRATOR', 'MEMBER', 'VIEWER'))
);
CREATE INDEX identity_memberships_by_account ON identity_memberships (account_id);

CREATE TABLE identity_sessions (
    session_id      TEXT        PRIMARY KEY,            -- SHA-256 of the random session token; the token itself is never stored
    account_id      UUID        NOT NULL REFERENCES identity_accounts,
    csrf_token_hash TEXT        NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL,
    last_seen_at    TIMESTAMPTZ NOT NULL,
    expires_at      TIMESTAMPTZ NOT NULL,
    revoked_at      TIMESTAMPTZ,
    CONSTRAINT identity_sessions_expiry_after_creation CHECK (expires_at > created_at),
    CONSTRAINT identity_sessions_id_format CHECK (session_id ~ '^[0-9a-f]{64}$'),
    CONSTRAINT identity_sessions_csrf_format CHECK (csrf_token_hash ~ '^[0-9a-f]{64}$')
);
CREATE INDEX identity_sessions_by_account ON identity_sessions (account_id);
CREATE INDEX identity_sessions_expiry ON identity_sessions (expires_at) WHERE revoked_at IS NULL;

CREATE TABLE identity_login_attempts (                  -- rate limiting window; pruned after the window
    attempt_id    UUID        PRIMARY KEY,
    username_key  TEXT        NOT NULL,                 -- lower(username), also for unknown names
    client_key    TEXT        NOT NULL,                 -- hashed client address
    succeeded     BOOLEAN     NOT NULL,
    attempted_at  TIMESTAMPTZ NOT NULL,
    CONSTRAINT identity_login_attempts_client_format CHECK (client_key ~ '^[0-9a-f]{64}$')
);
CREATE INDEX identity_login_attempts_window ON identity_login_attempts (username_key, attempted_at);
CREATE INDEX identity_login_attempts_by_client ON identity_login_attempts (client_key, attempted_at);
CREATE INDEX identity_login_attempts_by_time ON identity_login_attempts (attempted_at);

-- The default workspace, so that migrated V1 data has a home (specification 07).
INSERT INTO identity_workspaces (workspace_id, slug, name, is_default, created_at, updated_at)
VALUES (gen_random_uuid(), 'default', 'Default workspace', TRUE, now(), now());
