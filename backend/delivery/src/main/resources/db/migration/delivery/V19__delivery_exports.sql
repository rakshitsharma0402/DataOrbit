-- V2 M5 (#120): file exports (specification 03, section 4; specification 02, section 2.12). An export
-- copies one asset version, verified against its recorded size and SHA-256, into an object owned by
-- the export job's attempt; the row records destination, state, size and checksum. The job carries
-- the operational state (queued, running, retried, failed, cancelled); the row says what was
-- delivered. A row is never deleted.

CREATE TABLE delivery_exports (
    export_id          UUID        PRIMARY KEY,
    workspace_id       UUID        NOT NULL REFERENCES identity_workspaces,
    version_id         UUID        NOT NULL,
    destination        TEXT        NOT NULL,
    filename           TEXT        NOT NULL,
    state              TEXT        NOT NULL,
    job_id             UUID        NOT NULL,
    storage_provider   TEXT,
    storage_object_key TEXT,
    size_bytes         BIGINT,
    sha256             TEXT,
    failure_code       TEXT,
    created_by         UUID        REFERENCES identity_accounts,
    created_at         TIMESTAMPTZ NOT NULL,
    finished_at        TIMESTAMPTZ,
    CONSTRAINT delivery_exports_version_fk
        FOREIGN KEY (version_id, workspace_id) REFERENCES catalog_asset_versions (version_id, workspace_id),
    CONSTRAINT delivery_exports_job_fk
        FOREIGN KEY (job_id, workspace_id) REFERENCES execution_jobs (job_id, workspace_id),
    CONSTRAINT delivery_exports_destination_known CHECK (destination IN ('FILE')),
    CONSTRAINT delivery_exports_state_known CHECK (state IN ('REQUESTED', 'COMPLETED', 'FAILED')),
    CONSTRAINT delivery_exports_filename_length CHECK (char_length(filename) BETWEEN 1 AND 255),
    CONSTRAINT delivery_exports_completed_has_object CHECK ((state = 'COMPLETED') = (storage_object_key IS NOT NULL
        AND storage_provider IS NOT NULL AND size_bytes IS NOT NULL AND sha256 IS NOT NULL)),
    CONSTRAINT delivery_exports_failed_has_code CHECK ((state = 'FAILED') = (failure_code IS NOT NULL)),
    CONSTRAINT delivery_exports_finished CHECK ((state = 'REQUESTED') = (finished_at IS NULL)),
    CONSTRAINT delivery_exports_sha256_format CHECK (sha256 IS NULL OR sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT delivery_exports_size_not_negative CHECK (size_bytes IS NULL OR size_bytes >= 0),
    CONSTRAINT delivery_exports_job_unique UNIQUE (job_id)
);
CREATE INDEX delivery_exports_workspace_created ON delivery_exports (workspace_id, created_at DESC, export_id);
CREATE INDEX delivery_exports_version ON delivery_exports (version_id);
