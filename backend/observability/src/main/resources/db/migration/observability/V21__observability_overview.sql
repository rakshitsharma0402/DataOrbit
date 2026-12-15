-- V2 M5 (#122): the overview projection (specification 02, section 2.13; specification 03). The
-- projector turns each counted domain event into counter changes: one row per event and counter in
-- observability_overview_events (recorded once, idempotent on the event ID), summed per workspace,
-- counter and UTC day in observability_overview_counters. The counters are a cache of the events:
-- emptied, they are rebuilt from observability_overview_events (OverviewProjection.rebuild), which
-- runs at every start.

CREATE TABLE observability_overview_events (
    event_id     UUID        NOT NULL,
    counter      TEXT        NOT NULL,
    workspace_id UUID        NOT NULL,
    subject_id   TEXT,
    bucket_date  DATE        NOT NULL,
    delta        BIGINT      NOT NULL,
    occurred_at  TIMESTAMPTZ NOT NULL,
    CONSTRAINT observability_overview_events_pk PRIMARY KEY (event_id, counter),
    CONSTRAINT observability_overview_events_counter_length CHECK (char_length(counter) BETWEEN 1 AND 100),
    CONSTRAINT observability_overview_events_subject_length CHECK (char_length(subject_id) BETWEEN 1 AND 200)
);
CREATE INDEX observability_overview_events_subject ON observability_overview_events (counter, subject_id)
    WHERE subject_id IS NOT NULL;

CREATE TRIGGER observability_overview_events_no_update_or_delete
    BEFORE UPDATE OR DELETE ON observability_overview_events
    FOR EACH ROW EXECUTE FUNCTION reject_history_change();
CREATE TRIGGER observability_overview_events_no_truncate
    BEFORE TRUNCATE ON observability_overview_events
    FOR EACH STATEMENT EXECUTE FUNCTION reject_history_change();

CREATE TABLE observability_overview_counters (
    workspace_id UUID   NOT NULL,
    counter      TEXT   NOT NULL,
    bucket_date  DATE   NOT NULL,
    value        BIGINT NOT NULL,
    CONSTRAINT observability_overview_counters_pk PRIMARY KEY (workspace_id, counter, bucket_date)
);
