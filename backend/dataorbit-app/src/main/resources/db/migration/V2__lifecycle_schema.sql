-- DataOrbit lifecycle schema: the five application tables (handbook chapter 13).
--
-- One migration, so PostgreSQL's transactional DDL creates all five tables or none.
-- Conventions:
--   * Enumerated values are TEXT with a CHECK list (decision AK). Changing a list is a new migration.
--   * Every instant is TIMESTAMPTZ and is written as a UTC Instant by the application.
--   * Stored objects are provider + object key (StorageReference), never a filesystem path.
--   * Constraints are the second line of defence behind the application's conditional commands:
--     they reject structurally impossible rows, whoever writes them.
-- Never edit this file after merge (ADR-0001); add a new version instead.

-- Immutable policy revisions (chapter 14). A changed threshold is a new revision, never an update.
CREATE TABLE classification_policies (
    policy_id      UUID        PRIMARY KEY,
    revision       INTEGER     NOT NULL,
    hot_max_bytes  BIGINT      NOT NULL,
    warm_max_bytes BIGINT      NOT NULL,
    created_at     TIMESTAMPTZ NOT NULL,
    CONSTRAINT classification_policies_revision_unique UNIQUE (revision),
    CONSTRAINT classification_policies_revision_positive CHECK (revision > 0),
    CONSTRAINT classification_policies_hot_not_negative CHECK (hot_max_bytes >= 0),
    CONSTRAINT classification_policies_warm_above_hot CHECK (warm_max_bytes > hot_max_bytes)
);

-- One row per dataset: upload state, staged metadata and current disposition (chapters 07, 12, 13).
-- Upload state and disposition are separate dimensions; job state lives in processing_jobs.
CREATE TABLE datasets (
    dataset_id            UUID        PRIMARY KEY,
    original_filename     TEXT        NOT NULL,
    declared_size_bytes   BIGINT      NOT NULL,
    upload_state          TEXT        NOT NULL,
    upload_attempt_id     UUID,
    upload_owner_run_id   UUID,
    staged_provider       TEXT,
    staged_object_key     TEXT,
    safe_filename         TEXT,
    size_bytes            BIGINT,
    sha256                TEXT,
    disposition           TEXT        NOT NULL DEFAULT 'NONE',
    storage_tier          TEXT,
    retained_provider     TEXT,
    retained_object_key   TEXT,
    quarantine_expires_at TIMESTAMPTZ,
    created_at            TIMESTAMPTZ NOT NULL,
    updated_at            TIMESTAMPTZ NOT NULL,

    -- Values. The user's filename is untrusted metadata; it is bounded, never used as a key.
    CONSTRAINT datasets_original_filename_length CHECK (char_length(original_filename) <= 1024),
    CONSTRAINT datasets_declared_size_not_negative CHECK (declared_size_bytes >= 0),
    CONSTRAINT datasets_upload_state_known
        CHECK (upload_state IN ('INITIALIZED', 'UPLOADING', 'STAGED', 'RECOVERY_REQUIRED')),
    CONSTRAINT datasets_size_not_negative CHECK (size_bytes >= 0),
    CONSTRAINT datasets_sha256_format CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    -- The four public dispositions only; the internal expiry claim is a RUNNING maintenance task (decision AM).
    CONSTRAINT datasets_disposition_known CHECK (disposition IN ('NONE', 'STORED', 'QUARANTINED', 'EXPIRED')),
    CONSTRAINT datasets_storage_tier_known CHECK (storage_tier IN ('HOT', 'WARM', 'COLD')),

    -- A reference is a provider and a key together, or neither.
    CONSTRAINT datasets_staged_reference_pair CHECK ((staged_provider IS NULL) = (staged_object_key IS NULL)),
    CONSTRAINT datasets_retained_reference_pair CHECK ((retained_provider IS NULL) = (retained_object_key IS NULL)),

    -- Upload state (decision AL). A claim is an attempt plus its run owner; INITIALIZED has none.
    CONSTRAINT datasets_initialized_has_no_claim
        CHECK (upload_state <> 'INITIALIZED' OR (upload_attempt_id IS NULL AND upload_owner_run_id IS NULL)),
    CONSTRAINT datasets_uploading_has_claim
        CHECK (upload_state <> 'UPLOADING' OR (upload_attempt_id IS NOT NULL AND upload_owner_run_id IS NOT NULL)),
    CONSTRAINT datasets_recovery_names_attempt
        CHECK (upload_state <> 'RECOVERY_REQUIRED' OR upload_attempt_id IS NOT NULL),
    CONSTRAINT datasets_staged_has_metadata
        CHECK (upload_state <> 'STAGED' OR (staged_object_key IS NOT NULL AND safe_filename IS NOT NULL
                                            AND size_bytes IS NOT NULL AND sha256 IS NOT NULL)),

    -- Disposition (decision AL). Only staged bytes can have an outcome.
    CONSTRAINT datasets_outcome_needs_staged CHECK (disposition = 'NONE' OR upload_state = 'STAGED'),
    CONSTRAINT datasets_none_has_no_retained_object CHECK (disposition <> 'NONE' OR retained_object_key IS NULL),
    CONSTRAINT datasets_stored_has_retained_object CHECK (disposition <> 'STORED' OR retained_object_key IS NOT NULL),
    CONSTRAINT datasets_tier_only_when_stored CHECK ((storage_tier IS NOT NULL) = (disposition = 'STORED')),
    CONSTRAINT datasets_quarantined_has_object_and_expiry
        CHECK (disposition <> 'QUARANTINED' OR (retained_object_key IS NOT NULL AND quarantine_expires_at IS NOT NULL)),
    CONSTRAINT datasets_expired_keeps_expiry CHECK (disposition <> 'EXPIRED' OR quarantine_expires_at IS NOT NULL)
);

-- Paginated dataset inventory, newest first.
CREATE INDEX datasets_by_created_at ON datasets (created_at, dataset_id);

-- One row per Execute attempt (chapter 11). Old jobs stay as history across manual retries.
CREATE TABLE processing_jobs (
    job_id                UUID        PRIMARY KEY,
    dataset_id            UUID        NOT NULL,
    state                 TEXT        NOT NULL,
    owner_run_id          UUID        NOT NULL,
    -- Classification provenance: the exact size, tier and policy revision used (chapter 09).
    policy_id             UUID,
    classified_size_bytes BIGINT,
    storage_tier          TEXT,
    classified_at         TIMESTAMPTZ,
    safe_diagnostic       TEXT,
    created_at            TIMESTAMPTZ NOT NULL,
    updated_at            TIMESTAMPTZ NOT NULL,
    finished_at           TIMESTAMPTZ,

    CONSTRAINT processing_jobs_dataset_fk FOREIGN KEY (dataset_id) REFERENCES datasets (dataset_id),
    CONSTRAINT processing_jobs_policy_fk FOREIGN KEY (policy_id) REFERENCES classification_policies (policy_id),
    -- Lets events name a job together with its dataset.
    CONSTRAINT processing_jobs_job_dataset_unique UNIQUE (job_id, dataset_id),
    CONSTRAINT processing_jobs_state_known CHECK (state IN (
        'PENDING', 'VALIDATING', 'CLASSIFYING', 'STORING', 'QUARANTINING', 'COMPLETED', 'FAILED')),
    CONSTRAINT processing_jobs_storage_tier_known CHECK (storage_tier IN ('HOT', 'WARM', 'COLD')),
    CONSTRAINT processing_jobs_classified_size_not_negative CHECK (classified_size_bytes >= 0),
    CONSTRAINT processing_jobs_provenance_complete CHECK (
        (policy_id IS NULL) = (classified_size_bytes IS NULL)
        AND (policy_id IS NULL) = (storage_tier IS NULL)
        AND (policy_id IS NULL) = (classified_at IS NULL)),
    CONSTRAINT processing_jobs_safe_diagnostic_length CHECK (char_length(safe_diagnostic) <= 1000),
    CONSTRAINT processing_jobs_finished_when_terminal
        CHECK ((state IN ('COMPLETED', 'FAILED')) = (finished_at IS NOT NULL))
);

-- The approved invariant: at most one active processing job per dataset (chapter 13).
CREATE UNIQUE INDEX one_active_job_per_dataset
    ON processing_jobs (dataset_id)
    WHERE state IN ('PENDING', 'VALIDATING', 'CLASSIFYING', 'STORING', 'QUARANTINING');

-- Chronological job history per dataset.
CREATE INDEX processing_jobs_history ON processing_jobs (dataset_id, created_at);

-- Append-only transition and observation history (chapter 12). Upload events have no job.
CREATE TABLE processing_events (
    event_id       UUID        PRIMARY KEY,
    -- Insertion order, for stable pagination even when two events share occurred_at.
    event_sequence BIGINT      GENERATED ALWAYS AS IDENTITY,
    dataset_id     UUID        NOT NULL,
    job_id         UUID,
    event_type     TEXT        NOT NULL,
    occurred_at    TIMESTAMPTZ NOT NULL,
    payload        JSONB,

    CONSTRAINT processing_events_sequence_unique UNIQUE (event_sequence),
    CONSTRAINT processing_events_dataset_fk FOREIGN KEY (dataset_id) REFERENCES datasets (dataset_id),
    -- An event's job must belong to the same dataset. With job_id NULL the key is not checked.
    CONSTRAINT processing_events_job_fk
        FOREIGN KEY (job_id, dataset_id) REFERENCES processing_jobs (job_id, dataset_id),
    CONSTRAINT processing_events_type_format CHECK (event_type ~ '^[A-Z][A-Z0-9_]{0,63}$'),
    -- A small, safe JSON object; never raw CSV content.
    CONSTRAINT processing_events_payload_object CHECK (payload IS NULL OR jsonb_typeof(payload) = 'object'),
    CONSTRAINT processing_events_payload_size CHECK (payload IS NULL OR octet_length(payload::text) <= 16384)
);

CREATE INDEX processing_events_by_dataset ON processing_events (dataset_id, event_sequence);
CREATE INDEX processing_events_by_job ON processing_events (job_id, event_sequence);

-- Durable cleanup and expiry work (chapters 13 and 18). The task names the exact object it is
-- authorized to act on, so the target can be verified before anything is removed.
CREATE TABLE maintenance_tasks (
    task_id           UUID        PRIMARY KEY,
    dataset_id        UUID        NOT NULL,
    task_type         TEXT        NOT NULL,
    state             TEXT        NOT NULL,
    target_provider   TEXT        NOT NULL,
    target_object_key TEXT        NOT NULL,
    expected_sha256   TEXT        NOT NULL,
    due_at            TIMESTAMPTZ NOT NULL,
    owner_run_id      UUID,
    attempt_count     INTEGER     NOT NULL DEFAULT 0,
    last_error        TEXT,
    created_at        TIMESTAMPTZ NOT NULL,
    updated_at        TIMESTAMPTZ NOT NULL,

    CONSTRAINT maintenance_tasks_dataset_fk FOREIGN KEY (dataset_id) REFERENCES datasets (dataset_id),
    -- Reconciliation task types, if needed, arrive with Milestone 5 as a new migration (decision AM).
    CONSTRAINT maintenance_tasks_type_known CHECK (task_type IN ('STAGING_CLEANUP', 'QUARANTINE_EXPIRY')),
    CONSTRAINT maintenance_tasks_state_known
        CHECK (state IN ('PENDING', 'RUNNING', 'RETRY_PENDING', 'BLOCKED', 'COMPLETED')),
    CONSTRAINT maintenance_tasks_expected_sha256_format CHECK (expected_sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT maintenance_tasks_running_has_owner CHECK (state <> 'RUNNING' OR owner_run_id IS NOT NULL),
    CONSTRAINT maintenance_tasks_attempt_count_not_negative CHECK (attempt_count >= 0),
    CONSTRAINT maintenance_tasks_last_error_length CHECK (char_length(last_error) <= 1000)
);

-- Duplicate schedulers cannot create a second open task of the same kind for a dataset.
CREATE UNIQUE INDEX one_open_task_per_dataset_and_type
    ON maintenance_tasks (dataset_id, task_type)
    WHERE state <> 'COMPLETED';

-- Due work, oldest first.
CREATE INDEX maintenance_tasks_due ON maintenance_tasks (due_at) WHERE state IN ('PENDING', 'RETRY_PENDING');

-- History that must never change (decision AN): events are append-only and policy revisions are
-- immutable. Rejected with SQLSTATE DOR01, whoever tries.
CREATE FUNCTION reject_history_change() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'rows of % cannot be changed or removed', TG_TABLE_NAME USING ERRCODE = 'DOR01';
END;
$$;

CREATE TRIGGER processing_events_append_only
    BEFORE UPDATE OR DELETE ON processing_events
    FOR EACH ROW EXECUTE FUNCTION reject_history_change();
CREATE TRIGGER processing_events_no_truncate
    BEFORE TRUNCATE ON processing_events
    FOR EACH STATEMENT EXECUTE FUNCTION reject_history_change();

CREATE TRIGGER classification_policies_immutable
    BEFORE UPDATE OR DELETE ON classification_policies
    FOR EACH ROW EXECUTE FUNCTION reject_history_change();
CREATE TRIGGER classification_policies_no_truncate
    BEFORE TRUNCATE ON classification_policies
    FOR EACH STATEMENT EXECUTE FUNCTION reject_history_change();
