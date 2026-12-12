-- V2 M2 (#102): durable maintenance tasks of v2 (specification 03, section 3.6). M2 uses them for
-- VERSION_PURGE; M3 moves the V1 STAGING_CLEANUP and QUARANTINE_EXPIRY tasks here. Same states and
-- constraints as V1 maintenance_tasks, generalized from a dataset to a subject in a workspace.

CREATE TABLE execution_maintenance_tasks (
    task_id           UUID        PRIMARY KEY,
    workspace_id      UUID        NOT NULL REFERENCES identity_workspaces,
    task_type         TEXT        NOT NULL,             -- STAGING_CLEANUP | QUARANTINE_EXPIRY | VERSION_PURGE
    subject_id        UUID        NOT NULL,             -- ingestion request or asset version
    state             TEXT        NOT NULL,             -- PENDING | RUNNING | RETRY_PENDING | BLOCKED | COMPLETED
    target_provider   TEXT        NOT NULL,
    target_object_key TEXT        NOT NULL,
    expected_sha256   TEXT        NOT NULL,
    due_at            TIMESTAMPTZ NOT NULL,
    owner_run_id      UUID,
    attempt_count     INTEGER     NOT NULL DEFAULT 0,
    last_error        TEXT,
    created_at        TIMESTAMPTZ NOT NULL,
    updated_at        TIMESTAMPTZ NOT NULL,
    CONSTRAINT execution_tasks_type_known
        CHECK (task_type IN ('STAGING_CLEANUP', 'QUARANTINE_EXPIRY', 'VERSION_PURGE')),
    CONSTRAINT execution_tasks_state_known
        CHECK (state IN ('PENDING', 'RUNNING', 'RETRY_PENDING', 'BLOCKED', 'COMPLETED')),
    CONSTRAINT execution_tasks_expected_sha256_format CHECK (expected_sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT execution_tasks_running_has_owner CHECK (state <> 'RUNNING' OR owner_run_id IS NOT NULL),
    CONSTRAINT execution_tasks_attempt_count_not_negative CHECK (attempt_count >= 0),
    CONSTRAINT execution_tasks_last_error_length CHECK (char_length(last_error) <= 1000),
    CONSTRAINT execution_tasks_target_provider_format CHECK (target_provider ~ '^[a-z][a-z0-9-]*$'),
    CONSTRAINT execution_tasks_target_key_length CHECK (char_length(target_object_key) BETWEEN 1 AND 1024)
);
-- At most one open task per subject and type, so a purge is never scheduled twice.
CREATE UNIQUE INDEX execution_tasks_one_open
    ON execution_maintenance_tasks (subject_id, task_type) WHERE state <> 'COMPLETED';
CREATE INDEX execution_tasks_due ON execution_maintenance_tasks (due_at) WHERE state IN ('PENDING', 'RETRY_PENDING');
