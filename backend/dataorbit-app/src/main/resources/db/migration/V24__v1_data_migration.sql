-- V2 M6 (#124): the V1 data migration (specification 07, sections 3 and 6; job states of
-- specification 04, section 8).
--
-- It belongs to the assembly because it moves V1 rows into the tables of several domains. Flyway runs
-- every pending migration in one transaction (spring.flyway.group), so on an upgrade from V1 either the
-- whole v2 schema and this data migration commit, or the V1 database is left exactly as it was.
--
-- No stored byte is moved, rewritten or deleted: v2 rows point at the V1 object keys. Identifiers are
-- kept: a dataset ID is the ingestion request ID, and job, event and task IDs stay the same. The V1
-- tables are kept as read-only v1_archive_* tables. The checks at the end compare the copy with the
-- archived rows and abort the migration on any difference. Stored objects are checked against their
-- rows at the next startup, before anything is served (ingestion.application.V1ImportVerification),
-- and at any time with scripts/verify-migration.sh.
--
-- Never edit this file after merge (ADR-0001); add a new version instead.

-- 1. The classification policy table belongs to the Storage domain under its v2 name. Foreign keys,
--    constraints and the immutability triggers follow the rename.
ALTER TABLE classification_policies RENAME TO storage_classification_policies;

-- 2. Refuse rows that V1 itself never writes, with a message, instead of guessing.
DO $$
DECLARE
    problem TEXT;
BEGIN
    SELECT 'dataset ' || dataset_id || ' is STAGED without an upload attempt' INTO problem
    FROM datasets WHERE upload_state = 'STAGED' AND upload_attempt_id IS NULL LIMIT 1;
    IF problem IS NULL THEN
        SELECT 'dataset ' || d.dataset_id || ' has disposition ' || d.disposition || ' without a completed job'
        INTO problem
        FROM datasets d
        WHERE d.disposition <> 'NONE'
          AND NOT EXISTS (SELECT 1 FROM processing_jobs j WHERE j.dataset_id = d.dataset_id AND j.state = 'COMPLETED')
        LIMIT 1;
    END IF;
    IF problem IS NULL THEN
        SELECT 'dataset ' || d.dataset_id || ' is STORED without the classification of the job that stored it'
        INTO problem
        FROM datasets d JOIN processing_jobs j ON j.dataset_id = d.dataset_id AND j.state = 'COMPLETED'
        WHERE d.disposition = 'STORED' AND j.policy_id IS NULL
        LIMIT 1;
    END IF;
    IF problem IS NULL THEN
        SELECT 'dataset ' || dataset_id || ' has more than one completed job' INTO problem
        FROM processing_jobs WHERE state = 'COMPLETED' GROUP BY dataset_id HAVING count(*) > 1 LIMIT 1;
    END IF;
    IF problem IS NOT NULL THEN
        RAISE EXCEPTION 'V1 data migration refused: %. Restore the V1 backup and investigate under V1.', problem
            USING ERRCODE = 'DOR02';
    END IF;
END;
$$;

-- 3. One row per dataset with everything the inserts below need: the default workspace, the new asset,
--    version and edge IDs, the asset name, the latest job and the job that completed it.
CREATE TEMPORARY TABLE v1_import ON COMMIT DROP AS
WITH workspace AS (
    SELECT workspace_id FROM identity_workspaces WHERE is_default
), named AS (
    SELECT d.*,
           -- The asset name of v2 ingestion (IngestionRules.assetName): the file name without folders
           -- and without its extension, control characters removed, at most 200 characters.
           regexp_replace(left(regexp_replace(regexp_replace(
               CASE WHEN regexp_replace(d.original_filename, '^.*[/\\]', '') ~ '^.+\.[^.]*$'
                    THEN regexp_replace(regexp_replace(d.original_filename, '^.*[/\\]', ''), '\.[^.]*$', '')
                    ELSE regexp_replace(d.original_filename, '^.*[/\\]', '') END,
               '[[:cntrl:]]', '', 'g'), '^\s+|\s+$', '', 'g'), 200), '\s+$', '') AS stem
    FROM datasets d
)
SELECT n.dataset_id,
       w.workspace_id,
       CASE WHEN n.stem = '' THEN 'Ingested data' ELSE n.stem END AS base_name,
       gen_random_uuid() AS asset_id,
       gen_random_uuid() AS version_id,
       gen_random_uuid() AS edge_id,
       (SELECT j.job_id FROM processing_jobs j WHERE j.dataset_id = n.dataset_id
        ORDER BY j.created_at DESC, j.job_id DESC LIMIT 1) AS latest_job_id,
       (SELECT j.job_id FROM processing_jobs j WHERE j.dataset_id = n.dataset_id AND j.state = 'COMPLETED') AS completed_job_id
FROM named n CROSS JOIN workspace w;

-- The name of each new asset: the base name, unless a live asset already has it or an earlier stored
-- dataset takes it, then with the first 8 characters of the dataset ID appended (specification 07).
ALTER TABLE v1_import ADD COLUMN asset_name TEXT;
UPDATE v1_import i
SET asset_name = CASE
        WHEN ranked.position = 1 AND NOT EXISTS (
            SELECT 1 FROM catalog_assets a
            WHERE a.workspace_id = i.workspace_id AND a.state = 'ACTIVE' AND lower(a.name) = lower(i.base_name))
        THEN i.base_name
        ELSE regexp_replace(left(i.base_name, 189), '\s+$', '') || ' (' || left(i.dataset_id::text, 8) || ')'
    END
FROM (
    SELECT i2.dataset_id,
           row_number() OVER (PARTITION BY lower(i2.base_name) ORDER BY d.created_at, d.dataset_id) AS position
    FROM v1_import i2 JOIN datasets d ON d.dataset_id = i2.dataset_id
    WHERE d.disposition = 'STORED'
) ranked
WHERE ranked.dataset_id = i.dataset_id;

-- 4. Jobs: one INGESTION job with one attempt per V1 job (specification 04, section 8).
INSERT INTO execution_jobs (job_id, workspace_id, kind, subject_id, state, step, progress_percent, parameters,
        max_attempts, timeout_seconds, attempt_count, next_attempt_at, cancel_requested, failure_code,
        safe_diagnostic, created_by, created_at, updated_at, finished_at)
SELECT j.job_id, i.workspace_id, 'INGESTION', j.dataset_id,
       CASE WHEN j.state = 'COMPLETED' THEN 'SUCCEEDED'
            WHEN j.state = 'FAILED' AND NOT j.retry_blocked THEN 'FAILED'
            ELSE 'RECOVERY_REQUIRED' END,
       CASE WHEN j.state IN ('VALIDATING', 'CLASSIFYING', 'STORING', 'QUARANTINING') THEN j.state
            ELSE (SELECT substr(e.event_type, 5) FROM processing_events e
                  WHERE e.job_id = j.job_id
                    AND e.event_type IN ('JOB_VALIDATING', 'JOB_CLASSIFYING', 'JOB_STORING', 'JOB_QUARANTINING')
                  ORDER BY e.event_sequence DESC LIMIT 1) END,
       NULL, NULL, 3, 3600, 1, NULL, FALSE,
       CASE WHEN j.state = 'COMPLETED' THEN NULL
            WHEN j.state = 'FAILED' AND j.retry_blocked THEN 'V1_EVIDENCE_UNVERIFIED'
            WHEN j.state = 'FAILED' THEN 'V1_JOB_FAILED'
            ELSE 'V1_JOB_INTERRUPTED' END,
       j.safe_diagnostic, NULL, j.created_at, j.updated_at,
       CASE WHEN j.state = 'COMPLETED' OR (j.state = 'FAILED' AND NOT j.retry_blocked) THEN j.finished_at END
FROM processing_jobs j JOIN v1_import i ON i.dataset_id = j.dataset_id;

INSERT INTO execution_job_attempts (job_id, attempt, owner_run_id, state, started_at, deadline_at, finished_at,
        failure_code, retryable)
SELECT j.job_id, 1, j.owner_run_id,
       CASE WHEN j.state = 'COMPLETED' THEN 'SUCCEEDED' WHEN j.state = 'FAILED' THEN 'FAILED' ELSE 'INTERRUPTED' END,
       j.created_at, j.created_at + interval '1 hour', coalesce(j.finished_at, j.updated_at),
       CASE WHEN j.state = 'COMPLETED' THEN NULL
            WHEN j.state = 'FAILED' AND j.retry_blocked THEN 'V1_EVIDENCE_UNVERIFIED'
            WHEN j.state = 'FAILED' THEN 'V1_JOB_FAILED'
            ELSE 'V1_JOB_INTERRUPTED' END,
       CASE WHEN j.state = 'COMPLETED' THEN NULL ELSE FALSE END
FROM processing_jobs j;

INSERT INTO execution_job_events (event_id, job_id, workspace_id, event_type, occurred_at, payload)
SELECT e.event_id, e.job_id, i.workspace_id, e.event_type, e.occurred_at, e.payload
FROM processing_events e JOIN v1_import i ON i.dataset_id = e.dataset_id
WHERE e.job_id IS NOT NULL
ORDER BY e.event_sequence;

-- 5. Stored datasets become an asset with version 1 and its INGESTED_FROM lineage edge.
INSERT INTO catalog_assets (asset_id, workspace_id, name, asset_type, description, owner_account_id, state,
        created_at, created_by, updated_at)
SELECT i.asset_id, i.workspace_id, i.asset_name, 'DATASET', 'Migrated from DataOrbit V1.', NULL, 'ACTIVE',
       d.created_at, NULL, d.updated_at
FROM datasets d JOIN v1_import i ON i.dataset_id = d.dataset_id
WHERE d.disposition = 'STORED';

INSERT INTO catalog_asset_versions (version_id, asset_id, workspace_id, version_number, format_id, format_options,
        schema_id, storage_provider, storage_object_key, size_bytes, sha256, storage_tier, policy_id,
        policy_revision, source_job_id, state, created_at, created_by)
SELECT i.version_id, i.asset_id, i.workspace_id, 1, 'csv', '{"comments": "none", "delimiter": ","}'::jsonb,
       NULL, d.retained_provider, d.retained_object_key, d.size_bytes, d.sha256, d.storage_tier, j.policy_id,
       p.revision, j.job_id, 'AVAILABLE', j.finished_at, NULL
FROM datasets d
JOIN v1_import i ON i.dataset_id = d.dataset_id
JOIN processing_jobs j ON j.job_id = i.completed_job_id
JOIN storage_classification_policies p ON p.policy_id = j.policy_id
WHERE d.disposition = 'STORED';

INSERT INTO lineage_edges (edge_id, workspace_id, source_version_id, source_label, target_version_id, job_id,
        relation, pipeline_version_id, node_id, recorded_at)
SELECT i.edge_id, i.workspace_id, NULL,
       CASE WHEN left(regexp_replace(d.original_filename, '[[:cntrl:]]', '', 'g'), 500) = '' THEN 'file-upload'
            ELSE 'file-upload:' || left(regexp_replace(d.original_filename, '[[:cntrl:]]', '', 'g'), 500) END,
       i.version_id, i.completed_job_id, 'INGESTED_FROM', NULL, NULL, j.finished_at
FROM datasets d
JOIN v1_import i ON i.dataset_id = d.dataset_id
JOIN processing_jobs j ON j.job_id = i.completed_job_id
WHERE d.disposition = 'STORED';

-- 6. Every dataset becomes an ingestion request with the same ID. An UPLOADING dataset (the backend
--    stopped mid-upload) becomes RECOVERY_REQUIRED. Staging references are kept only for STAGED
--    requests, as v2 requires; the archived row keeps every V1 value.
INSERT INTO ingestion_requests (request_id, workspace_id, connector_id, target_asset_id, target_asset_name,
        new_asset_id, original_filename, declared_size_bytes, declared_format_id, format_options, upload_state,
        upload_attempt_id, upload_owner_run_id, staged_provider, staged_object_key, size_bytes, sha256,
        disposition, job_id, result_version_id, quarantine_provider, quarantine_object_key,
        quarantine_expires_at, validation_report, created_by, created_at, updated_at, migrated_from_v1)
SELECT d.dataset_id, i.workspace_id, 'file-upload', NULL,
       CASE WHEN d.disposition = 'STORED' THEN i.asset_name ELSE i.base_name END,
       CASE WHEN d.disposition = 'STORED' THEN i.asset_id ELSE gen_random_uuid() END,
       d.original_filename, d.declared_size_bytes, 'csv', '{"comments": "none", "delimiter": ","}'::jsonb,
       CASE WHEN d.upload_state = 'UPLOADING' THEN 'RECOVERY_REQUIRED' ELSE d.upload_state END,
       d.upload_attempt_id,
       CASE WHEN d.upload_state = 'INITIALIZED' THEN NULL ELSE d.upload_owner_run_id END,
       CASE WHEN d.upload_state = 'STAGED' THEN d.staged_provider END,
       CASE WHEN d.upload_state = 'STAGED' THEN d.staged_object_key END,
       CASE WHEN d.upload_state = 'STAGED' THEN d.size_bytes END,
       CASE WHEN d.upload_state = 'STAGED' THEN d.sha256 END,
       CASE d.disposition WHEN 'STORED' THEN 'REGISTERED' ELSE d.disposition END,
       i.latest_job_id,
       CASE WHEN d.disposition = 'STORED' THEN i.version_id END,
       CASE WHEN d.disposition = 'QUARANTINED' THEN d.retained_provider END,
       CASE WHEN d.disposition = 'QUARANTINED' THEN d.retained_object_key END,
       CASE WHEN d.disposition IN ('QUARANTINED', 'EXPIRED') THEN d.quarantine_expires_at END,
       NULL, NULL, d.created_at, d.updated_at, TRUE
FROM datasets d JOIN v1_import i ON i.dataset_id = d.dataset_id;

INSERT INTO ingestion_v1_events (event_id, v1_sequence, request_id, event_type, occurred_at, payload)
SELECT e.event_id, e.event_sequence, e.dataset_id, e.event_type, e.occurred_at, e.payload
FROM processing_events e
WHERE e.job_id IS NULL;

-- 7. Maintenance tasks keep their IDs, targets, checksums and due times. A RUNNING task's owner run is
--    gone and its outcome unknown, so it becomes BLOCKED for review.
INSERT INTO execution_maintenance_tasks (task_id, workspace_id, task_type, subject_id, state, target_provider,
        target_object_key, expected_sha256, due_at, owner_run_id, attempt_count, last_error, created_at, updated_at)
SELECT t.task_id, i.workspace_id, t.task_type, t.dataset_id,
       CASE WHEN t.state = 'RUNNING' THEN 'BLOCKED' ELSE t.state END,
       t.target_provider, t.target_object_key, t.expected_sha256, t.due_at, t.owner_run_id, t.attempt_count,
       CASE WHEN t.state = 'RUNNING'
            THEN 'V1 was running this task when it stopped; its outcome is unknown. Review it.'
            ELSE t.last_error END,
       t.created_at, t.updated_at
FROM maintenance_tasks t JOIN v1_import i ON i.dataset_id = t.dataset_id;

-- 8. The overview counts what was migrated, as if the events had been recorded when they happened.
INSERT INTO observability_overview_events (event_id, counter, workspace_id, subject_id, bucket_date, delta,
        occurred_at)
SELECT i.asset_id, c.counter, i.workspace_id, c.subject_id, (v.created_at AT TIME ZONE 'UTC')::date, c.delta,
       v.created_at
FROM v1_import i
JOIN catalog_asset_versions v ON v.version_id = i.version_id
CROSS JOIN LATERAL (VALUES ('assets', NULL::text, 1::bigint),
                           ('versions', NULL::text, 1::bigint),
                           ('storage.bytes', i.version_id::text, v.size_bytes),
                           ('ingestion.completed', NULL::text, 1::bigint)) AS c(counter, subject_id, delta);

INSERT INTO observability_overview_events (event_id, counter, workspace_id, subject_id, bucket_date, delta,
        occurred_at)
SELECT d.dataset_id, 'ingestion.quarantined', i.workspace_id, NULL, (j.finished_at AT TIME ZONE 'UTC')::date, 1,
       j.finished_at
FROM datasets d
JOIN v1_import i ON i.dataset_id = d.dataset_id
JOIN processing_jobs j ON j.job_id = i.completed_job_id
WHERE d.disposition IN ('QUARANTINED', 'EXPIRED');

INSERT INTO observability_overview_events (event_id, counter, workspace_id, subject_id, bucket_date, delta,
        occurred_at)
SELECT j.job_id, 'jobs.' || CASE WHEN j.state = 'SUCCEEDED' THEN 'succeeded'
                                 WHEN j.state = 'FAILED' THEN 'failed'
                                 ELSE 'recovery-required' END || '.INGESTION',
       j.workspace_id, NULL, (j.updated_at AT TIME ZONE 'UTC')::date, 1, j.updated_at
FROM execution_jobs j
WHERE j.job_id IN (SELECT job_id FROM processing_jobs);

-- 9. A one-time job detects and records the schema of every migrated version once the application
--    serves (specification 07, section 5, step 8). The default workspace is its subject.
INSERT INTO execution_jobs (job_id, workspace_id, kind, subject_id, state, max_attempts, timeout_seconds,
        attempt_count, cancel_requested, created_at, updated_at)
SELECT gen_random_uuid(), w.workspace_id, 'SCHEMA_BACKFILL', w.workspace_id, 'QUEUED', 3, 86400, 0, FALSE,
       now(), now()
FROM identity_workspaces w
WHERE w.is_default AND EXISTS (SELECT 1 FROM datasets WHERE disposition = 'STORED');

-- 10. What was migrated, for the startup verification of the stored objects.
INSERT INTO ingestion_v1_migration (migration_id, migrated_at, requests, registered, quarantined, jobs, job_events,
        upload_events, tasks)
SELECT 1, now(),
       (SELECT count(*) FROM datasets),
       (SELECT count(*) FROM datasets WHERE disposition = 'STORED'),
       (SELECT count(*) FROM datasets WHERE disposition = 'QUARANTINED'),
       (SELECT count(*) FROM processing_jobs),
       (SELECT count(*) FROM processing_events WHERE job_id IS NOT NULL),
       (SELECT count(*) FROM processing_events WHERE job_id IS NULL),
       (SELECT count(*) FROM maintenance_tasks)
WHERE EXISTS (SELECT 1 FROM datasets);

-- 11. The V1 tables are kept read-only as archives through v2.
ALTER TABLE datasets RENAME TO v1_archive_datasets;
ALTER TABLE processing_jobs RENAME TO v1_archive_processing_jobs;
ALTER TABLE processing_events RENAME TO v1_archive_processing_events;
ALTER TABLE maintenance_tasks RENAME TO v1_archive_maintenance_tasks;

CREATE TRIGGER v1_archive_datasets_read_only BEFORE INSERT OR UPDATE OR DELETE ON v1_archive_datasets
    FOR EACH ROW EXECUTE FUNCTION reject_history_change();
CREATE TRIGGER v1_archive_datasets_no_truncate BEFORE TRUNCATE ON v1_archive_datasets
    FOR EACH STATEMENT EXECUTE FUNCTION reject_history_change();
CREATE TRIGGER v1_archive_processing_jobs_read_only BEFORE INSERT OR UPDATE OR DELETE ON v1_archive_processing_jobs
    FOR EACH ROW EXECUTE FUNCTION reject_history_change();
CREATE TRIGGER v1_archive_processing_jobs_no_truncate BEFORE TRUNCATE ON v1_archive_processing_jobs
    FOR EACH STATEMENT EXECUTE FUNCTION reject_history_change();
-- processing_events already rejects update, delete and truncate (V2); inserts are refused now too.
CREATE TRIGGER v1_archive_processing_events_no_insert BEFORE INSERT ON v1_archive_processing_events
    FOR EACH ROW EXECUTE FUNCTION reject_history_change();
CREATE TRIGGER v1_archive_maintenance_tasks_read_only BEFORE INSERT OR UPDATE OR DELETE ON v1_archive_maintenance_tasks
    FOR EACH ROW EXECUTE FUNCTION reject_history_change();
CREATE TRIGGER v1_archive_maintenance_tasks_no_truncate BEFORE TRUNCATE ON v1_archive_maintenance_tasks
    FOR EACH STATEMENT EXECUTE FUNCTION reject_history_change();

-- 12. Verification (specification 07, section 6): the copy against the archived rows. Any difference
--     aborts the migration, and with it every pending migration of this run.
DO $$
DECLARE
    problem TEXT;
BEGIN
    IF (SELECT count(*) FROM v1_archive_datasets) <> (SELECT count(*) FROM ingestion_requests WHERE migrated_from_v1) THEN
        problem := 'datasets and migrated ingestion requests differ in number';
    ELSIF EXISTS (
            SELECT disposition, count(*) FROM (
                SELECT CASE disposition WHEN 'STORED' THEN 'REGISTERED' ELSE disposition END AS disposition
                FROM v1_archive_datasets) a GROUP BY disposition
            EXCEPT
            SELECT disposition, count(*) FROM ingestion_requests WHERE migrated_from_v1 GROUP BY disposition) THEN
        problem := 'dispositions differ';
    ELSIF (SELECT count(*) FROM v1_archive_datasets WHERE disposition = 'STORED')
            <> (SELECT count(*) FROM catalog_asset_versions v JOIN ingestion_requests r ON r.result_version_id = v.version_id
                WHERE r.migrated_from_v1)
       OR (SELECT count(*) FROM v1_archive_datasets WHERE disposition = 'STORED')
            <> (SELECT count(DISTINCT v.asset_id) FROM catalog_asset_versions v
                JOIN ingestion_requests r ON r.result_version_id = v.version_id WHERE r.migrated_from_v1) THEN
        problem := 'stored datasets, migrated assets and migrated versions differ in number';
    ELSIF (SELECT count(*) FROM v1_archive_processing_jobs)
            <> (SELECT count(*) FROM execution_jobs WHERE job_id IN (SELECT job_id FROM v1_archive_processing_jobs))
       OR (SELECT count(*) FROM v1_archive_processing_jobs)
            <> (SELECT count(*) FROM execution_job_attempts WHERE job_id IN (SELECT job_id FROM v1_archive_processing_jobs)) THEN
        problem := 'V1 jobs, migrated jobs and migrated attempts differ in number';
    ELSIF (SELECT count(*) FROM v1_archive_processing_events)
            <> (SELECT count(*) FROM execution_job_events WHERE event_id IN (SELECT event_id FROM v1_archive_processing_events))
             + (SELECT count(*) FROM ingestion_v1_events) THEN
        problem := 'V1 events and migrated events differ in number';
    ELSIF (SELECT count(*) FROM v1_archive_maintenance_tasks)
            <> (SELECT count(*) FROM execution_maintenance_tasks WHERE task_id IN (SELECT task_id FROM v1_archive_maintenance_tasks)) THEN
        problem := 'V1 tasks and migrated tasks differ in number';
    ELSIF EXISTS (
            SELECT 1 FROM v1_archive_processing_jobs j JOIN execution_jobs x ON x.job_id = j.job_id
            WHERE x.state IS DISTINCT FROM CASE WHEN j.state = 'COMPLETED' THEN 'SUCCEEDED'
                                                 WHEN j.state = 'FAILED' AND NOT j.retry_blocked THEN 'FAILED'
                                                 ELSE 'RECOVERY_REQUIRED' END) THEN
        problem := 'a migrated job state differs from the specification 04 mapping';
    ELSIF EXISTS (
            SELECT 1 FROM v1_archive_datasets d JOIN ingestion_requests r ON r.request_id = d.dataset_id
            JOIN catalog_asset_versions v ON v.version_id = r.result_version_id
            WHERE v.storage_provider <> d.retained_provider OR v.storage_object_key <> d.retained_object_key
               OR v.size_bytes <> d.size_bytes OR v.sha256 <> d.sha256 OR v.storage_tier <> d.storage_tier) THEN
        problem := 'a migrated version differs from its dataset';
    ELSIF EXISTS (
            SELECT 1 FROM catalog_asset_versions GROUP BY storage_provider, storage_object_key HAVING count(*) > 1) THEN
        problem := 'two versions share a stored object';
    END IF;
    IF problem IS NOT NULL THEN
        RAISE EXCEPTION 'V1 data migration verification failed: %. Nothing was changed.', problem
            USING ERRCODE = 'DOR02';
    END IF;
END;
$$;
