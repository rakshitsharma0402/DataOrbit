-- V2 M6 (#124): what the V1 data migration (V24, specification 07) needs from ingestion.
--
-- * ingestion_requests.migrated_from_v1 marks the requests that were V1 datasets.
-- * ingestion_v1_events keeps the V1 upload events (V1 processing_events without a job) with their
--   IDs, order, types, times and payloads; append-only like every event history.
-- * ingestion_v1_migration records, in one row, that a migration ran, what it copied and when the
--   stored objects were verified at startup (specification 07, section 6). It stays empty on an
--   installation that never ran V1 with data.

ALTER TABLE ingestion_requests ADD COLUMN migrated_from_v1 BOOLEAN NOT NULL DEFAULT FALSE;

CREATE TABLE ingestion_v1_events (
    event_id       UUID        PRIMARY KEY,
    v1_sequence    BIGINT      NOT NULL UNIQUE,
    request_id     UUID        NOT NULL REFERENCES ingestion_requests,
    event_type     TEXT        NOT NULL,
    occurred_at    TIMESTAMPTZ NOT NULL,
    payload        JSONB,
    CONSTRAINT ingestion_v1_events_type_format CHECK (event_type ~ '^[A-Z][A-Z0-9_]{0,63}$'),
    CONSTRAINT ingestion_v1_events_payload_object CHECK (payload IS NULL OR jsonb_typeof(payload) = 'object'),
    CONSTRAINT ingestion_v1_events_payload_size CHECK (payload IS NULL OR octet_length(payload::text) <= 16384)
);
CREATE INDEX ingestion_v1_events_by_request ON ingestion_v1_events (request_id, v1_sequence);

CREATE TRIGGER ingestion_v1_events_append_only BEFORE UPDATE OR DELETE ON ingestion_v1_events
    FOR EACH ROW EXECUTE FUNCTION reject_history_change();
CREATE TRIGGER ingestion_v1_events_no_truncate BEFORE TRUNCATE ON ingestion_v1_events
    FOR EACH STATEMENT EXECUTE FUNCTION reject_history_change();

CREATE TABLE ingestion_v1_migration (
    migration_id       SMALLINT    PRIMARY KEY DEFAULT 1,
    migrated_at        TIMESTAMPTZ NOT NULL,
    requests           INTEGER     NOT NULL,
    registered         INTEGER     NOT NULL,
    quarantined        INTEGER     NOT NULL,
    jobs               INTEGER     NOT NULL,
    job_events         INTEGER     NOT NULL,
    upload_events      INTEGER     NOT NULL,
    tasks              INTEGER     NOT NULL,
    verified_at        TIMESTAMPTZ,
    verified_objects   INTEGER,
    CONSTRAINT ingestion_v1_migration_one_row CHECK (migration_id = 1),
    CONSTRAINT ingestion_v1_migration_counts CHECK (requests >= 0 AND registered >= 0 AND quarantined >= 0
        AND jobs >= 0 AND job_events >= 0 AND upload_events >= 0 AND tasks >= 0),
    CONSTRAINT ingestion_v1_migration_verified CHECK ((verified_at IS NULL) = (verified_objects IS NULL))
);
