-- V2 M4 (#113): pipelines and their immutable versions (specification 03, section 4; specification 06).
-- A version stores the text as written (for display) and the canonical JSON form that runs use, with its
-- SHA-256 and validation result. Invalid versions are drafts and never run or become active.

CREATE TABLE pipelines_definitions (
    pipeline_id       UUID        PRIMARY KEY,
    workspace_id      UUID        NOT NULL REFERENCES identity_workspaces,
    name              TEXT        NOT NULL,
    description       TEXT,
    active_version_id UUID,
    state             TEXT        NOT NULL DEFAULT 'ACTIVE',
    created_by        UUID        REFERENCES identity_accounts,
    created_at        TIMESTAMPTZ NOT NULL,
    updated_at        TIMESTAMPTZ NOT NULL,
    CONSTRAINT pipelines_definitions_name_format CHECK (name ~ '^[a-z][a-z0-9-]{0,62}$'),
    CONSTRAINT pipelines_definitions_description_length CHECK (char_length(description) <= 4000),
    CONSTRAINT pipelines_definitions_state_known CHECK (state IN ('ACTIVE')),
    CONSTRAINT pipelines_definitions_id_workspace_unique UNIQUE (pipeline_id, workspace_id)
);
CREATE UNIQUE INDEX pipelines_definitions_live_name ON pipelines_definitions (workspace_id, name)
    WHERE state = 'ACTIVE';

CREATE TABLE pipelines_definition_versions (
    pipeline_version_id UUID        PRIMARY KEY,
    pipeline_id         UUID        NOT NULL,
    workspace_id        UUID        NOT NULL,
    version_number      INTEGER     NOT NULL,
    source_format       TEXT        NOT NULL,
    source_text         TEXT        NOT NULL,
    canonical           JSONB,
    schema_version      INTEGER     NOT NULL DEFAULT 1,
    sha256              TEXT,
    validation_state    TEXT        NOT NULL,
    validation_errors   JSONB       NOT NULL DEFAULT '[]'::jsonb,
    created_by          UUID        REFERENCES identity_accounts,
    created_at          TIMESTAMPTZ NOT NULL,
    CONSTRAINT pipelines_versions_pipeline_fk
        FOREIGN KEY (pipeline_id, workspace_id) REFERENCES pipelines_definitions (pipeline_id, workspace_id),
    CONSTRAINT pipelines_versions_number_positive CHECK (version_number >= 1),
    CONSTRAINT pipelines_versions_number_unique UNIQUE (pipeline_id, version_number),
    CONSTRAINT pipelines_versions_id_pipeline_unique UNIQUE (pipeline_version_id, pipeline_id),
    CONSTRAINT pipelines_versions_id_workspace_unique UNIQUE (pipeline_version_id, workspace_id),
    CONSTRAINT pipelines_versions_format_known CHECK (source_format IN ('YAML', 'JSON')),
    -- Specification 06, section 1: at most 256 KiB of text.
    CONSTRAINT pipelines_versions_text_bounded CHECK (octet_length(source_text) <= 262144),
    CONSTRAINT pipelines_versions_schema_version_known CHECK (schema_version = 1),
    CONSTRAINT pipelines_versions_state_known CHECK (validation_state IN ('VALID', 'INVALID')),
    CONSTRAINT pipelines_versions_errors_array
        CHECK (jsonb_typeof(validation_errors) = 'array' AND octet_length(validation_errors::text) <= 262144),
    CONSTRAINT pipelines_versions_valid_shape CHECK (
        (validation_state = 'VALID' AND canonical IS NOT NULL AND sha256 ~ '^[0-9a-f]{64}$'
            AND jsonb_array_length(validation_errors) = 0)
        OR (validation_state = 'INVALID' AND jsonb_array_length(validation_errors) > 0))
);

-- The active version is one of the pipeline's own versions.
ALTER TABLE pipelines_definitions ADD CONSTRAINT pipelines_definitions_active_version_fk
    FOREIGN KEY (active_version_id, pipeline_id)
    REFERENCES pipelines_definition_versions (pipeline_version_id, pipeline_id);

CREATE TRIGGER pipelines_definition_versions_immutable BEFORE UPDATE OR DELETE ON pipelines_definition_versions
    FOR EACH ROW EXECUTE FUNCTION reject_history_change();
CREATE TRIGGER pipelines_definition_versions_no_truncate BEFORE TRUNCATE ON pipelines_definition_versions
    FOR EACH STATEMENT EXECUTE FUNCTION reject_history_change();
