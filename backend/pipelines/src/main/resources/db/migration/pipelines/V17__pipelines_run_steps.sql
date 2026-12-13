-- V2 M4 (#114): the steps of pipeline runs (specification 03, section 4). A run is a PIPELINE_RUN job of
-- execution; each row describes one node of it. The rows are descriptive: outputs become visible only in
-- the job's finalize transaction, so a step that wrote an output names a version that is registered only
-- if the run succeeded. Rows are reset when a later attempt of the same job starts.

CREATE TABLE pipelines_run_steps (
    job_id              UUID        NOT NULL,
    node_id             TEXT        NOT NULL,
    workspace_id        UUID        NOT NULL,
    pipeline_version_id UUID        NOT NULL,
    position            SMALLINT    NOT NULL,
    node_type           TEXT        NOT NULL,
    job_attempt         SMALLINT    NOT NULL,
    state               TEXT        NOT NULL,
    attempts            SMALLINT    NOT NULL DEFAULT 0,
    started_at          TIMESTAMPTZ,
    finished_at         TIMESTAMPTZ,
    row_count           BIGINT,
    output_alias        TEXT,
    output_asset_id     UUID,
    output_version_id   UUID,
    output_size_bytes   BIGINT,
    output_sha256       TEXT,
    quality_outcome     TEXT,
    quality_results     JSONB,
    failure_code        TEXT,
    safe_diagnostic     TEXT,
    PRIMARY KEY (job_id, node_id),
    CONSTRAINT pipelines_run_steps_job_fk
        FOREIGN KEY (job_id, workspace_id) REFERENCES execution_jobs (job_id, workspace_id),
    CONSTRAINT pipelines_run_steps_version_fk
        FOREIGN KEY (pipeline_version_id, workspace_id)
        REFERENCES pipelines_definition_versions (pipeline_version_id, workspace_id),
    CONSTRAINT pipelines_run_steps_node_format CHECK (node_id ~ '^[a-z][a-z0-9_]{0,62}$'),
    CONSTRAINT pipelines_run_steps_position_positive CHECK (position >= 1),
    CONSTRAINT pipelines_run_steps_type_known CHECK (node_type IN ('sql', 'transform', 'quality', 'write')),
    CONSTRAINT pipelines_run_steps_attempt_positive CHECK (job_attempt >= 1 AND attempts >= 0 AND attempts <= 5),
    CONSTRAINT pipelines_run_steps_state_known CHECK (state IN
        ('PENDING', 'RUNNING', 'SUCCEEDED', 'FAILED', 'SKIPPED', 'CANCELLED', 'INTERRUPTED')),
    CONSTRAINT pipelines_run_steps_times CHECK (finished_at IS NULL OR started_at IS NULL OR finished_at >= started_at),
    CONSTRAINT pipelines_run_steps_rows CHECK (row_count IS NULL OR row_count >= 0),
    CONSTRAINT pipelines_run_steps_output_shape CHECK (
        (output_version_id IS NULL AND output_size_bytes IS NULL AND output_sha256 IS NULL)
        OR (node_type = 'write' AND output_alias IS NOT NULL AND output_asset_id IS NOT NULL
            AND output_size_bytes >= 0 AND output_sha256 ~ '^[0-9a-f]{64}$')),
    CONSTRAINT pipelines_run_steps_quality_known CHECK (quality_outcome IS NULL OR
        (node_type = 'quality' AND quality_outcome IN ('PASSED', 'FAILED', 'ERROR'))),
    CONSTRAINT pipelines_run_steps_quality_bounded CHECK (quality_results IS NULL
        OR (jsonb_typeof(quality_results) = 'array' AND octet_length(quality_results::text) <= 65536)),
    CONSTRAINT pipelines_run_steps_failure_shape CHECK (
        (failure_code IS NULL) = (safe_diagnostic IS NULL)
        AND (failure_code IS NULL OR failure_code ~ '^[A-Z][A-Z0-9_]{1,63}$')
        AND char_length(safe_diagnostic) <= 1000)
);
CREATE INDEX pipelines_run_steps_workspace ON pipelines_run_steps (workspace_id, job_id);
