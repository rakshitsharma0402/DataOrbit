package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * The V1 data migration (V24, specification 07, sections 3, 6 and 10) on a synthetic V1 database: the
 * schema as V1 1.0.0 left it (migrations 1 to 3) holding a row for every upload state, disposition, job
 * state (with and without a blocked retry) and task state its constraints allow, two policy revisions
 * and two stored datasets whose names collide, then every v2 migration in one transaction. Each V1 row
 * is followed to the v2 row it becomes. A database the migration refuses keeps every V1 row and no v2
 * table, because Flyway runs the pending migrations as one group.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class V1DataMigrationTest {

    private static final String SHA = "a".repeat(64);
    private static final String OTHER_SHA = "b".repeat(64);

    private TemporarySchema schema;
    private Connection db;

    @BeforeAll
    void migrateASyntheticV1Database() throws SQLException {
        schema = TemporarySchema.create();
        schema.migrateTo("3");
        db = schema.connection();
        execute(V1_ROWS);
        assertThat(schema.migrate().migrationsExecuted).isEqualTo(21);
    }

    @AfterAll
    void drop() throws SQLException {
        if (db != null) {
            db.close();
        }
        if (schema != null) {
            schema.close();
        }
    }

    @Nested
    class Requests {

        @Test
        void everyDatasetIsARequestWithTheSameId() throws SQLException {
            assertThat(strings("SELECT request_id || ' ' || upload_state || ' ' || disposition"
                    + " FROM ingestion_requests WHERE migrated_from_v1 ORDER BY request_id")).containsExactly(
                    d(1) + " INITIALIZED NONE",
                    d(2) + " RECOVERY_REQUIRED NONE",
                    d(3) + " RECOVERY_REQUIRED NONE",
                    d(4) + " STAGED NONE",
                    d(5) + " STAGED NONE",
                    d(6) + " STAGED NONE",
                    d(7) + " STAGED NONE",
                    d(8) + " STAGED REGISTERED",
                    d(9) + " STAGED REGISTERED",
                    d(10) + " STAGED QUARANTINED",
                    d(11) + " STAGED EXPIRED",
                    d(12) + " STAGED NONE",
                    d(13) + " STAGED NONE",
                    d(14) + " STAGED REGISTERED",
                    d(15) + " STAGED REGISTERED");
            assertThat(strings("SELECT count(*) FROM ingestion_requests WHERE NOT migrated_from_v1")).containsExactly("0");
        }

        @Test
        void requestsKeepTheirFactsAndPointAtTheirLatestJob() throws SQLException {
            assertThat(strings("SELECT concat_ws(' ', upload_attempt_id, upload_owner_run_id, staged_object_key,"
                    + " size_bytes, job_id, quarantine_object_key, quarantine_expires_at IS NOT NULL)"
                    + " FROM ingestion_requests WHERE request_id IN ('" + d(2) + "', '" + d(4) + "', '" + d(10)
                    + "', '" + d(11) + "', '" + d(14) + "') ORDER BY request_id")).containsExactly(
                    attempt(2) + " " + RUN + " f",
                    attempt(4) + " " + RUN + " staging/d4 10 f",
                    attempt(10) + " " + RUN + " staging/d10 10 " + j(10) + " quarantine/d10 t",
                    attempt(11) + " " + RUN + " staging/d11 10 " + j(11) + " t",
                    attempt(14) + " " + RUN + " staging/d14 30 " + j(140) + " f");
            assertThat(strings("SELECT target_asset_name FROM ingestion_requests WHERE request_id = '" + d(1) + "'"))
                    .containsExactly("initialized");
        }

        @Test
        void uploadEventsWithoutAJobAreKeptInOrder() throws SQLException {
            assertThat(strings("SELECT event_type FROM ingestion_v1_events ORDER BY v1_sequence"))
                    .containsExactly("UPLOAD_STARTED", "UPLOAD_STAGED");
        }
    }

    @Nested
    class Jobs {

        @Test
        void jobStatesFollowSpecification04() throws SQLException {
            assertThat(strings("SELECT job_id || ' ' || kind || ' ' || state || ' ' || coalesce(step, '-') || ' '"
                    + " || coalesce(failure_code, '-') || ' ' || (finished_at IS NOT NULL)"
                    + " FROM execution_jobs WHERE kind = 'INGESTION' ORDER BY job_id")).containsExactly(
                    j(5) + " INGESTION RECOVERY_REQUIRED - V1_JOB_INTERRUPTED false",
                    j(6) + " INGESTION RECOVERY_REQUIRED VALIDATING V1_JOB_INTERRUPTED false",
                    j(7) + " INGESTION RECOVERY_REQUIRED CLASSIFYING V1_JOB_INTERRUPTED false",
                    j(8) + " INGESTION SUCCEEDED VALIDATING - true",
                    j(9) + " INGESTION SUCCEEDED - - true",
                    j(10) + " INGESTION SUCCEEDED - - true",
                    j(11) + " INGESTION SUCCEEDED - - true",
                    j(12) + " INGESTION FAILED STORING V1_JOB_FAILED true",
                    j(13) + " INGESTION RECOVERY_REQUIRED - V1_EVIDENCE_UNVERIFIED false",
                    j(14) + " INGESTION FAILED - V1_JOB_FAILED true",
                    j(15) + " INGESTION SUCCEEDED - - true",
                    j(140) + " INGESTION SUCCEEDED - - true");
        }

        @Test
        void eachJobHasOneFinishedAttemptAndItsEvents() throws SQLException {
            assertThat(strings("SELECT a.state FROM execution_job_attempts a WHERE a.job_id IN ('" + j(5) + "', '"
                    + j(8) + "', '" + j(12) + "') ORDER BY a.job_id")).containsExactly("INTERRUPTED", "SUCCEEDED", "FAILED");
            assertThat(strings("SELECT count(*) FROM execution_job_attempts WHERE finished_at IS NULL")).containsExactly("0");
            assertThat(strings("SELECT event_type FROM execution_job_events WHERE job_id = '" + j(8)
                    + "' ORDER BY event_sequence")).containsExactly("JOB_STARTED", "JOB_VALIDATING", "JOB_COMPLETED");
        }

        @Test
        void aSchemaBackfillJobIsQueued() throws SQLException {
            assertThat(strings("SELECT j.state || ' ' || (j.subject_id = w.workspace_id) FROM execution_jobs j"
                    + " JOIN identity_workspaces w ON w.is_default WHERE j.kind = 'SCHEMA_BACKFILL'"))
                    .containsExactly("QUEUED true");
        }
    }

    @Nested
    class Catalog {

        @Test
        void storedDatasetsBecomeAssetsWithVersionOne() throws SQLException {
            assertThat(strings("SELECT a.name || ' ' || v.version_number || ' ' || v.storage_object_key || ' '"
                    + " || v.size_bytes || ' ' || v.sha256 || ' ' || v.storage_tier || ' ' || v.policy_revision || ' '"
                    + " || v.source_job_id || ' ' || v.state || ' ' || v.format_id || ' ' || (v.schema_id IS NULL)"
                    + " FROM catalog_asset_versions v JOIN catalog_assets a ON a.asset_id = v.asset_id"
                    + " ORDER BY v.size_bytes")).containsExactly(
                    "report 1 objects/d8 10 " + SHA + " HOT 100 " + j(8) + " AVAILABLE csv true",
                    "REPORT (d0000009) 1 objects/d9 20 " + OTHER_SHA + " WARM 101 " + j(9) + " AVAILABLE csv true",
                    "notes 1 objects/d14 30 " + SHA + " COLD 100 " + j(140) + " AVAILABLE csv true",
                    ".csv 1 objects/d15 40 " + SHA + " HOT 100 " + j(15) + " AVAILABLE csv true");
            assertThat(strings("SELECT count(*) FROM ingestion_requests r JOIN catalog_asset_versions v"
                    + " ON v.version_id = r.result_version_id JOIN catalog_assets a ON a.asset_id = v.asset_id"
                    + " WHERE r.new_asset_id = a.asset_id AND r.target_asset_name = a.name")).containsExactly("4");
        }

        @Test
        void eachVersionRecordsWhereItCameFrom() throws SQLException {
            assertThat(strings("SELECT e.source_label || ' ' || e.relation || ' ' || e.job_id FROM lineage_edges e"
                    + " ORDER BY e.job_id")).containsExactly(
                    "file-upload:sales/2026/report.csv INGESTED_FROM " + j(8),
                    "file-upload:REPORT.csv INGESTED_FROM " + j(9),
                    "file-upload:.csv INGESTED_FROM " + j(15),
                    "file-upload:notes INGESTED_FROM " + j(140));
        }
    }

    @Nested
    class TasksAndOverview {

        @Test
        void tasksKeepTheirTargetsAndARunningTaskIsBlocked() throws SQLException {
            assertThat(strings("SELECT task_type || ' ' || state || ' ' || target_object_key || ' '"
                    + " || coalesce(last_error, '-') FROM execution_maintenance_tasks ORDER BY task_id")).containsExactly(
                    "STAGING_CLEANUP COMPLETED staging/d8 -",
                    "QUARANTINE_EXPIRY PENDING quarantine/d10 -",
                    "STAGING_CLEANUP BLOCKED staging/d10 V1 was running this task when it stopped; its outcome is unknown. Review it.",
                    "QUARANTINE_EXPIRY COMPLETED quarantine/d11 -");
        }

        @Test
        void theOverviewCountsTheMigratedHistory() throws SQLException {
            assertThat(strings("SELECT counter || ' ' || sum(delta) FROM observability_overview_events"
                    + " GROUP BY counter ORDER BY counter")).containsExactly(
                    "assets 4",
                    "ingestion.completed 4",
                    "ingestion.quarantined 2",
                    "jobs.failed.INGESTION 2",
                    "jobs.recovery-required.INGESTION 4",
                    "jobs.succeeded.INGESTION 6",
                    "storage.bytes 100",
                    "versions 4");
        }

        @Test
        void whatWasMigratedIsRecordedAndNotYetVerified() throws SQLException {
            assertThat(strings("SELECT concat_ws(' ', requests, registered, quarantined, jobs, job_events,"
                    + " upload_events, tasks, verified_at IS NULL) FROM ingestion_v1_migration"))
                    .containsExactly("15 4 1 12 7 2 4 t");
        }
    }

    @Nested
    class Archive {

        @Test
        void theV1TablesAreKeptReadOnly() throws SQLException {
            assertThat(strings("SELECT count(*) FROM v1_archive_datasets")).containsExactly("15");
            assertThat(strings("SELECT count(*) FROM v1_archive_processing_jobs")).containsExactly("12");
            for (String change : List.of(
                    "UPDATE v1_archive_datasets SET original_filename = 'x'",
                    "DELETE FROM v1_archive_processing_jobs",
                    "UPDATE v1_archive_maintenance_tasks SET attempt_count = 9",
                    "INSERT INTO v1_archive_processing_events (event_id, dataset_id, event_type, occurred_at)"
                            + " VALUES (gen_random_uuid(), '" + d(1) + "', 'LATE', now())",
                    "TRUNCATE v1_archive_datasets CASCADE",
                    "UPDATE storage_classification_policies SET hot_max_bytes = 1")) {
                assertThatThrownBy(() -> execute(change)).as(change)
                        .isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("DOR01"));
            }
        }
    }

    @Nested
    class Refusals {

        @Test
        void aDatasetWithTwoCompletedJobsLeavesTheV1DatabaseUntouched() throws SQLException {
            try (TemporarySchema v1 = TemporarySchema.create()) {
                v1.migrateTo("3");
                try (Connection connection = v1.connection(); Statement statement = connection.createStatement()) {
                    statement.execute(V1_ROWS);
                    statement.execute("INSERT INTO processing_jobs (job_id, dataset_id, state, owner_run_id, policy_id,"
                            + " classified_size_bytes, storage_tier, classified_at, created_at, updated_at, finished_at)"
                            + " VALUES ('" + j(99) + "', '" + d(8) + "', 'COMPLETED', '" + RUN + "', '" + POLICY
                            + "', 10, 'HOT', TIMESTAMPTZ '2026-01-01 12:00Z', TIMESTAMPTZ '2026-01-01 12:00Z',"
                            + " TIMESTAMPTZ '2026-01-01 12:00Z', TIMESTAMPTZ '2026-01-01 12:00Z')");
                }

                assertThatThrownBy(v1::migrate).isInstanceOf(FlywayException.class)
                        .hasMessageContaining("V1 data migration refused")
                        .hasMessageContaining(d(8) + " has more than one completed job");

                assertThat(v1.appliedMigrations()).containsExactly("1:true", "2:true", "3:true");
                assertThat(v1.hasTable("datasets")).isTrue();
                assertThat(v1.hasTable("classification_policies")).isTrue();
                assertThat(v1.hasTable("identity_workspaces")).isFalse();
                assertThat(v1.hasTable("ingestion_requests")).isFalse();
            }
        }

        @Test
        void anEmptyV1DatabaseMigratesWithoutABackfillOrARecord() throws SQLException {
            try (TemporarySchema empty = TemporarySchema.create()) {
                empty.migrateTo("3");
                assertThat(empty.migrate().migrationsExecuted).isEqualTo(21);
                try (Connection connection = empty.connection(); Statement statement = connection.createStatement();
                        ResultSet rows = statement.executeQuery("SELECT (SELECT count(*) FROM execution_jobs)"
                                + " + (SELECT count(*) FROM ingestion_v1_migration)")) {
                    rows.next();
                    assertThat(rows.getLong(1)).isZero();
                }
            }
        }
    }

    // ---- The synthetic V1 database -----------------------------------------------------------

    private static final String RUN = "f0000001-0000-4000-8000-000000000000";
    private static final String POLICY = "b0000001-0000-4000-8000-000000000000";
    private static final String POLICY_2 = "b0000002-0000-4000-8000-000000000000";

    private static String d(int n) {
        return "d%07d-0000-4000-8000-000000000000".formatted(n);
    }

    private static String j(int n) {
        return "a%07d-0000-4000-8000-000000000000".formatted(n);
    }

    private static String attempt(int n) {
        return "9%07d-0000-4000-8000-000000000000".formatted(n);
    }

    private static String task(int n) {
        return "c%07d-0000-4000-8000-000000000000".formatted(n);
    }

    private static String event(int n) {
        return "e%07d-0000-4000-8000-000000000000".formatted(n);
    }

    private static String dataset(int n, String filename, String uploadState, String disposition, long size,
            String sha, String tier, String retainedKey, boolean expiry) {
        boolean claimed = !uploadState.equals("INITIALIZED");
        boolean staged = uploadState.equals("STAGED");
        return ("INSERT INTO datasets (dataset_id, original_filename, declared_size_bytes, upload_state,"
                + " upload_attempt_id, upload_owner_run_id, staged_provider, staged_object_key, safe_filename,"
                + " size_bytes, sha256, disposition, storage_tier, retained_provider, retained_object_key,"
                + " quarantine_expires_at, created_at, updated_at) VALUES ('%s', '%s', %d, '%s', %s, %s, %s, %s, %s,"
                + " %s, %s, '%s', %s, %s, %s, %s, TIMESTAMPTZ '2026-01-01 10:00Z' + interval '%d minutes',"
                + " TIMESTAMPTZ '2026-01-01 11:00Z');\n").formatted(
                d(n), filename, size, uploadState,
                claimed ? "'" + attempt(n) + "'" : "NULL",
                claimed ? "'" + RUN + "'" : "NULL",
                staged ? "'local'" : "NULL",
                staged ? "'staging/d" + n + "'" : "NULL",
                staged ? "'d" + n + ".csv'" : "NULL",
                staged ? Long.toString(size) : "NULL",
                staged ? "'" + sha + "'" : "NULL",
                disposition,
                tier == null ? "NULL" : "'" + tier + "'",
                retainedKey == null ? "NULL" : "'local'",
                retainedKey == null ? "NULL" : "'" + retainedKey + "'",
                expiry ? "TIMESTAMPTZ '2026-02-01 10:00Z'" : "NULL",
                n);
    }

    private static String job(int n, int dataset, String state, String tier, long size, boolean retryBlocked, int minute) {
        boolean terminal = state.equals("COMPLETED") || state.equals("FAILED");
        return ("INSERT INTO processing_jobs (job_id, dataset_id, state, owner_run_id, policy_id, classified_size_bytes,"
                + " storage_tier, classified_at, safe_diagnostic, created_at, updated_at, finished_at, retry_blocked)"
                + " VALUES ('%s', '%s', '%s', '%s', %s, %s, %s, %s, %s, TIMESTAMPTZ '2026-01-01 10:30Z' + interval"
                + " '%d minutes', TIMESTAMPTZ '2026-01-01 10:31Z' + interval '%d minutes', %s, %s);\n").formatted(
                j(n), d(dataset), state, RUN,
                tier == null ? "NULL" : "'" + POLICY + "'",
                tier == null ? "NULL" : Long.toString(size),
                tier == null ? "NULL" : "'" + tier + "'",
                tier == null ? "NULL" : "TIMESTAMPTZ '2026-01-01 10:30Z'",
                state.equals("FAILED") ? "'The job failed.'" : "NULL",
                minute, minute,
                terminal ? "TIMESTAMPTZ '2026-01-01 10:32Z' + interval '" + minute + " minutes'" : "NULL",
                retryBlocked);
    }

    private static String event(int n, int dataset, Integer job, String type) {
        return ("INSERT INTO processing_events (event_id, dataset_id, job_id, event_type, occurred_at, payload)"
                + " VALUES ('%s', '%s', %s, '%s', TIMESTAMPTZ '2026-01-01 10:30Z' + interval '%d seconds', '{}');\n")
                .formatted(event(n), d(dataset), job == null ? "NULL" : "'" + j(job) + "'", type, n);
    }

    private static String task(int n, int dataset, String type, String state, String key) {
        return ("INSERT INTO maintenance_tasks (task_id, dataset_id, task_type, state, target_provider,"
                + " target_object_key, expected_sha256, due_at, owner_run_id, created_at, updated_at) VALUES ('%s',"
                + " '%s', '%s', '%s', 'local', '%s', '%s', TIMESTAMPTZ '2026-01-08 10:00Z', %s,"
                + " TIMESTAMPTZ '2026-01-01 11:00Z', TIMESTAMPTZ '2026-01-01 11:00Z');\n").formatted(
                task(n), d(dataset), type, state, key, SHA, state.equals("RUNNING") ? "'" + RUN + "'" : "NULL");
    }

    /** Rows for every upload state, disposition, job state (with and without a blocked retry) and task state. */
    private static final String V1_ROWS = String.join("",
            "INSERT INTO classification_policies (policy_id, revision, hot_max_bytes, warm_max_bytes, created_at)"
                    + " VALUES ('" + POLICY + "', 100, 15, 35, TIMESTAMPTZ '2026-01-01 09:00Z'),"
                    + " ('" + POLICY_2 + "', 101, 15, 25, TIMESTAMPTZ '2026-01-01 09:30Z');\n",
            dataset(1, "initialized.csv", "INITIALIZED", "NONE", 10, SHA, null, null, false),
            dataset(2, "uploading.csv", "UPLOADING", "NONE", 10, SHA, null, null, false),
            dataset(3, "recovery.csv", "RECOVERY_REQUIRED", "NONE", 10, SHA, null, null, false),
            dataset(4, "staged.csv", "STAGED", "NONE", 10, SHA, null, null, false),
            dataset(5, "pending.csv", "STAGED", "NONE", 10, SHA, null, null, false),
            dataset(6, "validating.csv", "STAGED", "NONE", 10, SHA, null, null, false),
            dataset(7, "classifying.csv", "STAGED", "NONE", 10, SHA, null, null, false),
            dataset(8, "sales/2026/report.csv", "STAGED", "STORED", 10, SHA, "HOT", "objects/d8", false),
            dataset(9, "REPORT.csv", "STAGED", "STORED", 20, OTHER_SHA, "WARM", "objects/d9", false),
            dataset(10, "invalid.csv", "STAGED", "QUARANTINED", 10, SHA, null, "quarantine/d10", true),
            dataset(11, "expired.csv", "STAGED", "EXPIRED", 10, SHA, null, null, true),
            dataset(12, "failed.csv", "STAGED", "NONE", 10, SHA, null, null, false),
            dataset(13, "blocked.csv", "STAGED", "NONE", 10, SHA, null, null, false),
            dataset(14, "notes", "STAGED", "STORED", 30, SHA, "COLD", "objects/d14", false),
            dataset(15, ".csv", "STAGED", "STORED", 40, SHA, "HOT", "objects/d15", false),
            job(5, 5, "PENDING", null, 0, false, 5),
            job(6, 6, "VALIDATING", null, 0, false, 6),
            job(7, 7, "CLASSIFYING", "HOT", 10, false, 7),
            job(8, 8, "COMPLETED", "HOT", 10, false, 8),
            job(9, 9, "COMPLETED", "WARM", 20, false, 9).replace(POLICY, POLICY_2),
            job(10, 10, "COMPLETED", null, 0, false, 10),
            job(11, 11, "COMPLETED", null, 0, false, 11),
            job(12, 12, "FAILED", null, 0, false, 12),
            job(13, 13, "FAILED", null, 0, true, 13),
            job(14, 14, "FAILED", null, 0, false, 14),
            job(140, 14, "COMPLETED", "COLD", 30, false, 20),
            job(15, 15, "COMPLETED", "HOT", 40, false, 15),
            event(1, 8, null, "UPLOAD_STARTED"),
            event(2, 8, null, "UPLOAD_STAGED"),
            event(3, 8, 8, "JOB_STARTED"),
            event(4, 8, 8, "JOB_VALIDATING"),
            event(5, 8, 8, "JOB_COMPLETED"),
            event(6, 6, 6, "JOB_VALIDATING"),
            event(7, 7, 7, "JOB_VALIDATING"),
            event(8, 7, 7, "JOB_CLASSIFYING"),
            event(9, 12, 12, "JOB_STORING"),
            task(1, 8, "STAGING_CLEANUP", "COMPLETED", "staging/d8"),
            task(2, 10, "QUARANTINE_EXPIRY", "PENDING", "quarantine/d10"),
            task(3, 10, "STAGING_CLEANUP", "RUNNING", "staging/d10"),
            task(4, 11, "QUARANTINE_EXPIRY", "COMPLETED", "quarantine/d11"));

    // ---- Helpers -----------------------------------------------------------------------------

    private void execute(String sql) throws SQLException {
        try (Statement statement = db.createStatement()) {
            statement.execute(sql);
        }
    }

    private List<String> strings(String sql) throws SQLException {
        try (Statement statement = db.createStatement(); ResultSet rows = statement.executeQuery(sql)) {
            List<String> values = new ArrayList<>();
            while (rows.next()) {
                values.add(rows.getString(1));
            }
            return values;
        }
    }
}
