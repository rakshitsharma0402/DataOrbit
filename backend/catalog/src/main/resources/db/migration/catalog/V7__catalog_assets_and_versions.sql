-- V2 M2 (#102): the catalog (specification 03, section 3.2). Assets and versions are never
-- physically deleted: deletion is a state with evidence (book 5.12), so other domains may reference
-- them.
--
-- Refinements of the specification's shape:
-- * schema_id gets its foreign key to formats_schemas when that table arrives (#104), and
--   source_job_id gets its foreign key to execution_jobs in M3 (specification 03, section 4).
-- * policy_revision copies the revision number of the immutable classification policy row, so the
--   catalog can show it without reading another domain's table.
-- * deletion_requested_at on assets records an asset deletion request.

CREATE TABLE catalog_assets (
    asset_id         UUID        PRIMARY KEY,
    workspace_id     UUID        NOT NULL REFERENCES identity_workspaces,
    name             TEXT        NOT NULL,
    asset_type       TEXT        NOT NULL,              -- DATASET in v2; FILE, TABLE, STREAM reserved
    description      TEXT,
    owner_account_id UUID        REFERENCES identity_accounts,
    state            TEXT        NOT NULL,              -- ACTIVE | DELETED
    deleted_at       TIMESTAMPTZ,
    deleted_by       UUID        REFERENCES identity_accounts,
    created_at       TIMESTAMPTZ NOT NULL,
    created_by       UUID        REFERENCES identity_accounts,
    updated_at       TIMESTAMPTZ NOT NULL,
    CONSTRAINT catalog_assets_workspace_unique UNIQUE (asset_id, workspace_id),
    CONSTRAINT catalog_assets_type_known CHECK (asset_type IN ('DATASET')),
    CONSTRAINT catalog_assets_state_known CHECK (state IN ('ACTIVE', 'DELETED')),
    CONSTRAINT catalog_assets_deleted_consistent CHECK ((state = 'DELETED') = (deleted_at IS NOT NULL)),
    CONSTRAINT catalog_assets_deleted_by_only_when_deleted CHECK (deleted_by IS NULL OR deleted_at IS NOT NULL),
    CONSTRAINT catalog_assets_name_length CHECK (char_length(name) BETWEEN 1 AND 200),
    CONSTRAINT catalog_assets_name_trimmed CHECK (name = btrim(name)),
    CONSTRAINT catalog_assets_description_length CHECK (char_length(description) <= 4000)
);
-- Names are unique among live assets of a workspace; a deleted asset frees its name.
CREATE UNIQUE INDEX catalog_assets_live_name ON catalog_assets (workspace_id, lower(name)) WHERE state = 'ACTIVE';
CREATE INDEX catalog_assets_search ON catalog_assets (workspace_id, state, updated_at DESC);

CREATE TABLE catalog_asset_versions (
    version_id             UUID        PRIMARY KEY,
    asset_id               UUID        NOT NULL,
    workspace_id           UUID        NOT NULL,
    version_number         INTEGER     NOT NULL,        -- 1, 2, 3 ... per asset
    format_id              TEXT        NOT NULL,        -- csv | json | jsonl | parquet
    format_options         JSONB,                       -- CSV dialect: delimiter, comment lines, BOM
    schema_id              UUID,                        -- formats_schemas, foreign key added in #104
    storage_provider       TEXT        NOT NULL,
    storage_object_key     TEXT        NOT NULL,
    size_bytes             BIGINT      NOT NULL,
    sha256                 TEXT        NOT NULL,
    storage_tier           TEXT        NOT NULL,        -- HOT | WARM | COLD, from the classification policy
    policy_id              UUID        NOT NULL REFERENCES classification_policies,  -- renamed in M6
    policy_revision        INTEGER     NOT NULL,
    source_job_id          UUID,                        -- execution_jobs, foreign key added in M3
    state                  TEXT        NOT NULL,        -- AVAILABLE | DELETED | PURGED
    deleted_at             TIMESTAMPTZ,
    deleted_by             UUID        REFERENCES identity_accounts,
    purge_after            TIMESTAMPTZ,
    purged_at              TIMESTAMPTZ,
    created_at             TIMESTAMPTZ NOT NULL,
    created_by             UUID        REFERENCES identity_accounts,  -- NULL for system and migrated versions
    CONSTRAINT catalog_versions_asset_fk FOREIGN KEY (asset_id, workspace_id)
        REFERENCES catalog_assets (asset_id, workspace_id),
    CONSTRAINT catalog_versions_workspace_unique UNIQUE (version_id, workspace_id),
    CONSTRAINT catalog_versions_number_unique UNIQUE (asset_id, version_number),
    CONSTRAINT catalog_versions_number_positive CHECK (version_number > 0),
    CONSTRAINT catalog_versions_format_known CHECK (format_id IN ('csv', 'json', 'jsonl', 'parquet')),
    CONSTRAINT catalog_versions_format_options_object
        CHECK (format_options IS NULL OR jsonb_typeof(format_options) = 'object'),
    CONSTRAINT catalog_versions_provider_format CHECK (storage_provider ~ '^[a-z][a-z0-9-]*$'),
    CONSTRAINT catalog_versions_key_length CHECK (char_length(storage_object_key) BETWEEN 1 AND 1024),
    CONSTRAINT catalog_versions_size_not_negative CHECK (size_bytes >= 0),
    CONSTRAINT catalog_versions_sha256_format CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT catalog_versions_tier_known CHECK (storage_tier IN ('HOT', 'WARM', 'COLD')),
    CONSTRAINT catalog_versions_policy_revision_positive CHECK (policy_revision > 0),
    CONSTRAINT catalog_versions_state_known CHECK (state IN ('AVAILABLE', 'DELETED', 'PURGED')),
    -- Deletion is a state with evidence, never a removed row (book 5.12).
    CONSTRAINT catalog_versions_available_not_deleted
        CHECK (state <> 'AVAILABLE' OR (deleted_at IS NULL AND deleted_by IS NULL AND purge_after IS NULL AND purged_at IS NULL)),
    CONSTRAINT catalog_versions_deleted_has_window
        CHECK (state = 'AVAILABLE' OR (deleted_at IS NOT NULL AND purge_after > deleted_at)),
    CONSTRAINT catalog_versions_purged_consistent CHECK ((state = 'PURGED') = (purged_at IS NOT NULL)),
    CONSTRAINT catalog_versions_purged_after_window CHECK (purged_at IS NULL OR purged_at >= purge_after),
    -- Two versions never share an object, so purging one can never remove another's bytes.
    CONSTRAINT catalog_versions_object_key_unique UNIQUE (storage_provider, storage_object_key)
);
CREATE INDEX catalog_versions_by_asset ON catalog_asset_versions (asset_id, version_number DESC);
CREATE INDEX catalog_versions_purge_due ON catalog_asset_versions (purge_after) WHERE state = 'DELETED';

CREATE TABLE catalog_tags (
    tag_id       UUID        PRIMARY KEY,
    workspace_id UUID        NOT NULL REFERENCES identity_workspaces,
    name         TEXT        NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL,
    CONSTRAINT catalog_tags_workspace_unique UNIQUE (tag_id, workspace_id),
    CONSTRAINT catalog_tags_name_format CHECK (name ~ '^[a-z0-9][a-z0-9_.-]{0,62}$')
);
CREATE UNIQUE INDEX catalog_tags_name_unique ON catalog_tags (workspace_id, name);

CREATE TABLE catalog_asset_tags (
    asset_id     UUID NOT NULL,
    tag_id       UUID NOT NULL,
    workspace_id UUID NOT NULL,
    PRIMARY KEY (asset_id, tag_id),
    CONSTRAINT catalog_asset_tags_asset_fk FOREIGN KEY (asset_id, workspace_id)
        REFERENCES catalog_assets (asset_id, workspace_id),
    CONSTRAINT catalog_asset_tags_tag_fk FOREIGN KEY (tag_id, workspace_id)
        REFERENCES catalog_tags (tag_id, workspace_id)
);
CREATE INDEX catalog_asset_tags_by_tag ON catalog_asset_tags (tag_id);

-- Rows of versions are never removed, and their stored facts never change: only the deletion
-- columns move forward (AVAILABLE -> DELETED -> PURGED).
CREATE FUNCTION catalog_versions_guard() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'asset versions are never deleted' USING ERRCODE = 'DOR01';
    END IF;
    IF NEW.version_id IS DISTINCT FROM OLD.version_id
            OR NEW.asset_id IS DISTINCT FROM OLD.asset_id
            OR NEW.workspace_id IS DISTINCT FROM OLD.workspace_id
            OR NEW.version_number IS DISTINCT FROM OLD.version_number
            OR NEW.format_id IS DISTINCT FROM OLD.format_id
            OR NEW.format_options IS DISTINCT FROM OLD.format_options
            OR (OLD.schema_id IS NOT NULL AND NEW.schema_id IS DISTINCT FROM OLD.schema_id)
            OR NEW.storage_provider IS DISTINCT FROM OLD.storage_provider
            OR NEW.storage_object_key IS DISTINCT FROM OLD.storage_object_key
            OR NEW.size_bytes IS DISTINCT FROM OLD.size_bytes
            OR NEW.sha256 IS DISTINCT FROM OLD.sha256
            OR NEW.storage_tier IS DISTINCT FROM OLD.storage_tier
            OR NEW.policy_id IS DISTINCT FROM OLD.policy_id
            OR NEW.policy_revision IS DISTINCT FROM OLD.policy_revision
            OR NEW.source_job_id IS DISTINCT FROM OLD.source_job_id
            OR NEW.created_at IS DISTINCT FROM OLD.created_at
            OR NEW.created_by IS DISTINCT FROM OLD.created_by THEN
        RAISE EXCEPTION 'the stored facts of an asset version never change' USING ERRCODE = 'DOR01';
    END IF;
    IF (OLD.state = 'DELETED' AND NEW.state = 'AVAILABLE') OR (OLD.state = 'PURGED' AND NEW.state <> 'PURGED') THEN
        RAISE EXCEPTION 'an asset version state only moves forward' USING ERRCODE = 'DOR01';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER catalog_versions_guard_update BEFORE UPDATE ON catalog_asset_versions
    FOR EACH ROW EXECUTE FUNCTION catalog_versions_guard();
CREATE TRIGGER catalog_versions_guard_delete BEFORE DELETE ON catalog_asset_versions
    FOR EACH ROW EXECUTE FUNCTION catalog_versions_guard();
CREATE TRIGGER catalog_versions_no_truncate BEFORE TRUNCATE ON catalog_asset_versions
    FOR EACH STATEMENT EXECUTE FUNCTION reject_history_change();
CREATE TRIGGER catalog_assets_no_delete BEFORE DELETE ON catalog_assets
    FOR EACH ROW EXECUTE FUNCTION reject_history_change();
CREATE TRIGGER catalog_assets_no_truncate BEFORE TRUNCATE ON catalog_assets
    FOR EACH STATEMENT EXECUTE FUNCTION reject_history_change();
