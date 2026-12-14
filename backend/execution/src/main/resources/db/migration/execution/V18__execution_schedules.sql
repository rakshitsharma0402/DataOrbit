-- V2 M4 (#116): schedules that start jobs (specification 03, section 3.6; specification 06, section 2.2).
-- A schedule belongs to a subject of one job kind (in v2 a pipeline, whose active version it runs).
-- Publishing a new active version replaces the subject's schedules in the publishing transaction: the
-- old rows become REPLACED and stay, because jobs they started point at them. A fire moves next_fire_at
-- to the first slot after the time of the fire, so slots missed while the application was stopped
-- collapse into one run.

CREATE TABLE execution_schedules (
    schedule_id       UUID        PRIMARY KEY,
    workspace_id      UUID        NOT NULL REFERENCES identity_workspaces,
    kind              TEXT        NOT NULL,
    subject_id        UUID        NOT NULL,
    position          SMALLINT    NOT NULL,
    schedule_type     TEXT        NOT NULL,
    run_at            TIMESTAMPTZ,
    cron_expression   TEXT,
    time_zone         TEXT        NOT NULL DEFAULT 'UTC',
    parameters        JSONB       NOT NULL DEFAULT '{}'::jsonb,
    state             TEXT        NOT NULL,
    next_fire_at      TIMESTAMPTZ,
    last_fired_at     TIMESTAMPTZ,
    last_outcome      TEXT,
    last_job_id       UUID,
    last_failure_code TEXT,
    created_by        UUID        REFERENCES identity_accounts,
    created_at        TIMESTAMPTZ NOT NULL,
    updated_at        TIMESTAMPTZ NOT NULL,
    CONSTRAINT execution_schedules_kind_known CHECK (kind IN ('PIPELINE_RUN')),
    CONSTRAINT execution_schedules_position CHECK (position BETWEEN 0 AND 99),
    CONSTRAINT execution_schedules_type_fields CHECK (
        (schedule_type = 'ONCE' AND run_at IS NOT NULL AND cron_expression IS NULL)
        OR (schedule_type = 'CRON' AND cron_expression IS NOT NULL AND run_at IS NULL)),
    CONSTRAINT execution_schedules_cron_length CHECK (char_length(cron_expression) <= 200),
    CONSTRAINT execution_schedules_time_zone_length CHECK (char_length(time_zone) BETWEEN 1 AND 64),
    CONSTRAINT execution_schedules_parameters_size CHECK (octet_length(parameters::text) <= 12288),
    CONSTRAINT execution_schedules_state_known CHECK (state IN ('ACTIVE', 'PAUSED', 'FINISHED', 'REPLACED')),
    CONSTRAINT execution_schedules_active_has_next CHECK ((state = 'ACTIVE') = (next_fire_at IS NOT NULL)),
    CONSTRAINT execution_schedules_outcome_known CHECK (last_outcome IN ('STARTED', 'NOT_STARTED')),
    CONSTRAINT execution_schedules_outcome_fired CHECK ((last_outcome IS NULL) = (last_fired_at IS NULL)),
    CONSTRAINT execution_schedules_started_has_job CHECK ((last_outcome = 'STARTED') = (last_job_id IS NOT NULL)),
    CONSTRAINT execution_schedules_failure_code_format CHECK (last_failure_code ~ '^[A-Z][A-Z0-9_]{1,63}$'),
    CONSTRAINT execution_schedules_failure_only_when_not_started
        CHECK ((last_outcome = 'NOT_STARTED') = (last_failure_code IS NOT NULL))
);
CREATE INDEX execution_schedules_due ON execution_schedules (next_fire_at) WHERE state = 'ACTIVE';
CREATE INDEX execution_schedules_by_subject ON execution_schedules (kind, subject_id, position);

ALTER TABLE execution_jobs ADD COLUMN schedule_id UUID REFERENCES execution_schedules;
