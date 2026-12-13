-- V2 M3 (#108): ingestion requests (specification 03, section 3.5). The V1 three-phase upload, scoped
-- to a workspace and ending in a registered asset version or quarantine. Upload state, job state and
-- disposition stay three separate dimensions (specification 04). Every V1 datasets constraint is
-- carried over; V1's STORED becomes REGISTERED plus the catalog version that holds the bytes, and the
-- quarantine object is recorded here (no separate quarantine table).

CREATE TABLE ingestion_requests (
    request_id            UUID        PRIMARY KEY,
    workspace_id          UUID        NOT NULL REFERENCES identity_workspaces,
    connector_id          TEXT        NOT NULL,
    target_asset_id       UUID,
    target_asset_name     TEXT,
    new_asset_id          UUID,
    original_filename     TEXT,
    declared_size_bytes   BIGINT,
    declared_format_id    TEXT        NOT NULL,
    format_options        JSONB       NOT NULL DEFAULT '{}'::jsonb,
    upload_state          TEXT        NOT NULL,
    upload_attempt_id     UUID,
    upload_owner_run_id   UUID,
    staged_provider       TEXT,
    staged_object_key     TEXT,
    size_bytes            BIGINT,
    sha256                TEXT,
    disposition           TEXT        NOT NULL DEFAULT 'NONE',
    job_id                UUID,
    result_version_id     UUID,
    quarantine_provider   TEXT,
    quarantine_object_key TEXT,
    quarantine_expires_at TIMESTAMPTZ,
    validation_report     JSONB,
    created_by            UUID        REFERENCES identity_accounts,
    created_at            TIMESTAMPTZ NOT NULL,
    updated_at            TIMESTAMPTZ NOT NULL,

    CONSTRAINT ingestion_requests_request_workspace_unique UNIQUE (request_id, workspace_id),
    CONSTRAINT ingestion_requests_target_asset_fk
        FOREIGN KEY (target_asset_id, workspace_id) REFERENCES catalog_assets (asset_id, workspace_id),
    CONSTRAINT ingestion_requests_result_version_fk
        FOREIGN KEY (result_version_id, workspace_id) REFERENCES catalog_asset_versions (version_id, workspace_id),
    CONSTRAINT ingestion_requests_job_fk
        FOREIGN KEY (job_id, workspace_id) REFERENCES execution_jobs (job_id, workspace_id),

    -- Values. The user's filename is untrusted metadata; it is bounded and never part of a key.
    CONSTRAINT ingestion_requests_connector_format CHECK (connector_id ~ '^[a-z][a-z0-9-]{1,62}$'),
    CONSTRAINT ingestion_requests_original_filename_length CHECK (char_length(original_filename) <= 1024),
    CONSTRAINT ingestion_requests_declared_size_not_negative CHECK (declared_size_bytes >= 0),
    CONSTRAINT ingestion_requests_format_known CHECK (declared_format_id IN ('csv', 'json', 'jsonl', 'parquet')),
    CONSTRAINT ingestion_requests_format_options_object CHECK (jsonb_typeof(format_options) = 'object'),
    CONSTRAINT ingestion_requests_upload_state_known
        CHECK (upload_state IN ('INITIALIZED', 'UPLOADING', 'STAGED', 'RECOVERY_REQUIRED')),
    CONSTRAINT ingestion_requests_size_not_negative CHECK (size_bytes >= 0),
    CONSTRAINT ingestion_requests_sha256_format CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ingestion_requests_disposition_known
        CHECK (disposition IN ('NONE', 'REGISTERED', 'QUARANTINED', 'EXPIRED')),
    CONSTRAINT ingestion_requests_validation_report_bounded
        CHECK (octet_length(validation_report::text) <= 65536),

    -- The target: an existing asset, or a new one with its name and the ID it will be registered under.
    CONSTRAINT ingestion_requests_one_target
        CHECK ((target_asset_id IS NULL) <> (target_asset_name IS NULL)),
    CONSTRAINT ingestion_requests_new_asset_has_id CHECK ((target_asset_name IS NULL) = (new_asset_id IS NULL)),
    CONSTRAINT ingestion_requests_target_name_length CHECK (char_length(target_asset_name) BETWEEN 1 AND 200),

    -- A reference is a provider and a key together, or neither.
    CONSTRAINT ingestion_requests_staged_reference_pair
        CHECK ((staged_provider IS NULL) = (staged_object_key IS NULL)),
    CONSTRAINT ingestion_requests_quarantine_reference_pair
        CHECK ((quarantine_provider IS NULL) = (quarantine_object_key IS NULL)),

    -- Upload state (V1 decision AL). A claim is an attempt plus its run owner; INITIALIZED has none.
    CONSTRAINT ingestion_requests_initialized_has_no_claim
        CHECK (upload_state <> 'INITIALIZED' OR (upload_attempt_id IS NULL AND upload_owner_run_id IS NULL)),
    CONSTRAINT ingestion_requests_uploading_has_claim
        CHECK (upload_state <> 'UPLOADING' OR (upload_attempt_id IS NOT NULL AND upload_owner_run_id IS NOT NULL)),
    CONSTRAINT ingestion_requests_recovery_names_attempt
        CHECK (upload_state <> 'RECOVERY_REQUIRED' OR upload_attempt_id IS NOT NULL),
    CONSTRAINT ingestion_requests_staged_has_metadata
        CHECK (upload_state <> 'STAGED' OR (staged_object_key IS NOT NULL AND size_bytes IS NOT NULL
                                            AND sha256 IS NOT NULL AND upload_attempt_id IS NOT NULL)),
    CONSTRAINT ingestion_requests_staged_object_only_when_staged
        CHECK (staged_object_key IS NULL OR upload_state = 'STAGED'),

    -- Jobs and disposition (V1 decision AL). Only staged bytes are processed or have an outcome.
    CONSTRAINT ingestion_requests_job_needs_staged CHECK (job_id IS NULL OR upload_state = 'STAGED'),
    CONSTRAINT ingestion_requests_outcome_needs_staged CHECK (disposition = 'NONE' OR upload_state = 'STAGED'),
    CONSTRAINT ingestion_requests_outcome_needs_job CHECK (disposition = 'NONE' OR job_id IS NOT NULL),
    CONSTRAINT ingestion_requests_registered_has_version
        CHECK ((result_version_id IS NOT NULL) = (disposition = 'REGISTERED')),
    CONSTRAINT ingestion_requests_quarantine_object_only_when_quarantined
        CHECK ((quarantine_object_key IS NOT NULL) = (disposition = 'QUARANTINED')),
    CONSTRAINT ingestion_requests_quarantined_has_expiry
        CHECK (disposition NOT IN ('QUARANTINED', 'EXPIRED') OR quarantine_expires_at IS NOT NULL),
    CONSTRAINT ingestion_requests_expiry_only_when_quarantined
        CHECK (quarantine_expires_at IS NULL OR disposition IN ('QUARANTINED', 'EXPIRED'))
);

-- Requests of a workspace, newest first.
CREATE INDEX ingestion_requests_by_workspace ON ingestion_requests (workspace_id, created_at DESC, request_id);
-- Startup upload recovery looks at UPLOADING rows only.
CREATE INDEX ingestion_requests_uploading ON ingestion_requests (upload_owner_run_id) WHERE upload_state = 'UPLOADING';
