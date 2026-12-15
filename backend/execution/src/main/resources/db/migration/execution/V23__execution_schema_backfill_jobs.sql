-- V2 M6 (#124): the one-time SCHEMA_BACKFILL job that the V1 data migration queues (specification 07,
-- section 5, step 8). It detects the schema of every migrated CSV version and records it; progress is
-- that of a normal job.

ALTER TABLE execution_jobs DROP CONSTRAINT execution_jobs_kind_known;
ALTER TABLE execution_jobs ADD CONSTRAINT execution_jobs_kind_known
    CHECK (kind IN ('INGESTION', 'PIPELINE_RUN', 'EXPORT', 'SCHEMA_BACKFILL'));
