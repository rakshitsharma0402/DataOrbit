-- V2 M5 (#121): the audit log (specification 02, section 2.11; specification 03). One row per audited
-- domain event, recorded by the outbox listener of governance. Idempotent on the event ID; rows are
-- never edited or removed (the same trigger as the other append-only histories). The audit ID is the
-- order in which entries were recorded and serves as the log's sequence.
-- No foreign keys: an audit entry is a record of what happened and outlives what it names.

CREATE TABLE governance_audit_log (
    audit_id         BIGINT      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id         UUID        NOT NULL,
    workspace_id     UUID,
    actor_type       TEXT        NOT NULL,
    actor_account_id UUID,
    action           TEXT        NOT NULL,
    resource_type    TEXT,
    resource_id      TEXT,
    occurred_at      TIMESTAMPTZ NOT NULL,
    recorded_at      TIMESTAMPTZ NOT NULL,
    correlation_id   UUID        NOT NULL,
    details          JSONB       NOT NULL,
    CONSTRAINT governance_audit_log_event_once UNIQUE (event_id),
    CONSTRAINT governance_audit_log_actor_known CHECK (actor_type IN ('ACCOUNT', 'SYSTEM')),
    CONSTRAINT governance_audit_log_actor_account
        CHECK ((actor_type = 'ACCOUNT') = (actor_account_id IS NOT NULL)),
    CONSTRAINT governance_audit_log_action_length CHECK (char_length(action) BETWEEN 1 AND 200),
    CONSTRAINT governance_audit_log_resource_complete CHECK ((resource_type IS NULL) = (resource_id IS NULL)),
    CONSTRAINT governance_audit_log_resource_type_length CHECK (char_length(resource_type) BETWEEN 1 AND 100),
    CONSTRAINT governance_audit_log_resource_id_length CHECK (char_length(resource_id) BETWEEN 1 AND 200),
    CONSTRAINT governance_audit_log_details_object CHECK (jsonb_typeof(details) = 'object')
);
-- Newest first per workspace; the platform log is the rows without a workspace.
CREATE INDEX governance_audit_log_workspace ON governance_audit_log (workspace_id, audit_id DESC);
CREATE INDEX governance_audit_log_platform ON governance_audit_log (audit_id DESC) WHERE workspace_id IS NULL;
CREATE INDEX governance_audit_log_actor ON governance_audit_log (actor_account_id, audit_id DESC)
    WHERE actor_account_id IS NOT NULL;
CREATE INDEX governance_audit_log_resource ON governance_audit_log (resource_type, resource_id)
    WHERE resource_type IS NOT NULL;

CREATE TRIGGER governance_audit_log_no_update_or_delete
    BEFORE UPDATE OR DELETE ON governance_audit_log
    FOR EACH ROW EXECUTE FUNCTION reject_history_change();
CREATE TRIGGER governance_audit_log_no_truncate
    BEFORE TRUNCATE ON governance_audit_log
    FOR EACH STATEMENT EXECUTE FUNCTION reject_history_change();
