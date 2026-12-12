-- V2 M3 (#107): durable jobs of every kind (specification 03, section 3.6; specification 04). A job is
-- one requested piece of work; an attempt is one try of it by one application run. Every state change
-- is a conditional update fenced on job, state, attempt and owner run (specification 04, section 3).
-- execution_schedules and the schedule_id column arrive in M4.

CREATE TABLE execution_jobs (
    job_id           UUID        PRIMARY KEY,
    workspace_id     UUID        NOT NULL REFERENCES identity_workspaces,
    kind             TEXT        NOT NULL,
    subject_id       UUID        NOT NULL,
    state            TEXT        NOT NULL,
    step             TEXT,
    progress_percent SMALLINT,
    parameters       JSONB,
    max_attempts     SMALLINT    NOT NULL,
    timeout_seconds  INTEGER     NOT NULL,
    attempt_count    SMALLINT    NOT NULL DEFAULT 0,
    next_attempt_at  TIMESTAMPTZ,
    cancel_requested BOOLEAN     NOT NULL DEFAULT FALSE,
    failure_code     TEXT,
    safe_diagnostic  TEXT,
    created_by       UUID        REFERENCES identity_accounts,
    created_at       TIMESTAMPTZ NOT NULL,
    updated_at       TIMESTAMPTZ NOT NULL,
    finished_at      TIMESTAMPTZ,
    CONSTRAINT execution_jobs_workspace_unique UNIQUE (job_id, workspace_id),
    CONSTRAINT execution_jobs_kind_known CHECK (kind IN ('INGESTION', 'PIPELINE_RUN', 'EXPORT')),
    CONSTRAINT execution_jobs_state_known CHECK (state IN
        ('QUEUED', 'RUNNING', 'RETRY_PENDING', 'RECOVERY_REQUIRED', 'SUCCEEDED', 'FAILED', 'CANCELLED')),
    CONSTRAINT execution_jobs_step_format CHECK (step ~ '^[A-Za-z0-9][A-Za-z0-9_.-]{0,63}$'),
    CONSTRAINT execution_jobs_progress_range CHECK (progress_percent BETWEEN 0 AND 100),
    CONSTRAINT execution_jobs_attempts CHECK (max_attempts >= 1 AND attempt_count BETWEEN 0 AND max_attempts),
    CONSTRAINT execution_jobs_timeout_positive CHECK (timeout_seconds >= 1),
    CONSTRAINT execution_jobs_retry_has_time CHECK ((state = 'RETRY_PENDING') = (next_attempt_at IS NOT NULL)),
    CONSTRAINT execution_jobs_finished_when_terminal
        CHECK ((state IN ('SUCCEEDED', 'FAILED', 'CANCELLED')) = (finished_at IS NOT NULL)),
    CONSTRAINT execution_jobs_failure_code_format CHECK (failure_code ~ '^[A-Z][A-Z0-9_]{1,63}$'),
    CONSTRAINT execution_jobs_safe_diagnostic_length CHECK (char_length(safe_diagnostic) <= 1000),
    CONSTRAINT execution_jobs_parameters_size CHECK (octet_length(parameters::text) <= 16384)
);
-- At most one active job per subject (V1: one active job per dataset). RECOVERY_REQUIRED is active on
-- purpose: no second job may start on a subject whose last outcome is unknown.
CREATE UNIQUE INDEX execution_jobs_one_active_per_subject ON execution_jobs (kind, subject_id)
    WHERE state IN ('QUEUED', 'RUNNING', 'RETRY_PENDING', 'RECOVERY_REQUIRED');
CREATE INDEX execution_jobs_queue ON execution_jobs (created_at) WHERE state = 'QUEUED';
CREATE INDEX execution_jobs_retry_due ON execution_jobs (next_attempt_at) WHERE state = 'RETRY_PENDING';
CREATE INDEX execution_jobs_by_workspace ON execution_jobs (workspace_id, created_at DESC);
CREATE INDEX execution_jobs_by_subject ON execution_jobs (subject_id, created_at DESC);

CREATE TABLE execution_job_attempts (
    job_id        UUID        NOT NULL REFERENCES execution_jobs,
    attempt       SMALLINT    NOT NULL,
    owner_run_id  UUID        NOT NULL,
    state         TEXT        NOT NULL,
    started_at    TIMESTAMPTZ NOT NULL,
    deadline_at   TIMESTAMPTZ NOT NULL,
    finished_at   TIMESTAMPTZ,
    failure_code  TEXT,
    retryable     BOOLEAN,
    PRIMARY KEY (job_id, attempt),
    CONSTRAINT execution_attempts_number_positive CHECK (attempt >= 1),
    CONSTRAINT execution_attempts_state_known
        CHECK (state IN ('RUNNING', 'SUCCEEDED', 'FAILED', 'CANCELLED', 'TIMED_OUT', 'INTERRUPTED')),
    CONSTRAINT execution_attempts_finished CHECK ((state = 'RUNNING') = (finished_at IS NULL)),
    CONSTRAINT execution_attempts_deadline_after_start CHECK (deadline_at > started_at),
    CONSTRAINT execution_attempts_failure_code_format CHECK (failure_code ~ '^[A-Z][A-Z0-9_]{1,63}$')
);
-- At most one running attempt per job.
CREATE UNIQUE INDEX execution_attempts_one_running ON execution_job_attempts (job_id) WHERE state = 'RUNNING';
CREATE INDEX execution_attempts_running_by_owner ON execution_job_attempts (owner_run_id) WHERE state = 'RUNNING';

CREATE TABLE execution_job_events (
    event_id       UUID        PRIMARY KEY,
    event_sequence BIGINT      GENERATED ALWAYS AS IDENTITY UNIQUE,
    job_id         UUID        NOT NULL,
    workspace_id   UUID        NOT NULL,
    event_type     TEXT        NOT NULL,
    occurred_at    TIMESTAMPTZ NOT NULL,
    payload        JSONB,
    FOREIGN KEY (job_id, workspace_id) REFERENCES execution_jobs (job_id, workspace_id),
    CONSTRAINT execution_job_events_type_format CHECK (event_type ~ '^[A-Z][A-Z0-9_]{0,63}$'),
    CONSTRAINT execution_job_events_payload_size CHECK (octet_length(payload::text) <= 16384)
);
CREATE INDEX execution_job_events_by_job ON execution_job_events (job_id, event_sequence);
-- Job history is recorded once and never edited.
CREATE TRIGGER execution_job_events_no_update BEFORE UPDATE OR DELETE ON execution_job_events
    FOR EACH ROW EXECUTE FUNCTION reject_history_change();
CREATE TRIGGER execution_job_events_no_truncate BEFORE TRUNCATE ON execution_job_events
    FOR EACH STATEMENT EXECUTE FUNCTION reject_history_change();
