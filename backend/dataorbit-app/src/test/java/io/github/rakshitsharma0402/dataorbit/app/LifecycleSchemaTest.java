package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * The lifecycle schema (handbook chapter 13, V2__lifecycle_schema.sql). Every constraint is shown
 * rejecting the row it exists to reject, identified by SQLSTATE and constraint name, next to a row
 * it must accept. Runs on its own temporary schema in dataorbit_test, migrated to version 3: the V1
 * schema as V1 1.0.0 left it, which the V1 data migration (V24, {@link V1DataMigrationTest}) reads
 * and then keeps as read-only v1_archive_* tables.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LifecycleSchemaTest {

    private static final String CHECK = "23514";
    private static final String UNIQUE = "23505";
    private static final String FOREIGN_KEY = "23503";
    private static final String NOT_NULL = "23502";
    private static final String IMMUTABLE = "DOR01";

    private static final String SHA = "a".repeat(64);
    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    private TemporarySchema schema;
    private Connection db;

    @BeforeAll
    void migrate() throws SQLException {
        schema = TemporarySchema.create();
        schema.migrateTo("3");
        db = schema.connection();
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
    class Migrations {

        @Test
        void applyToAnEmptySchemaOnceAndAreRecorded() throws SQLException {
            try (TemporarySchema fresh = TemporarySchema.create()) {
                assertThat(fresh.migrate().migrationsExecuted).isEqualTo(24);
                assertThat(fresh.migrate().migrationsExecuted).isZero();

                assertThat(fresh.appliedMigrations()).containsExactly("1:true", "2:true", "3:true", "4:true", "5:true", "6:true", "7:true", "8:true", "9:true", "10:true", "11:true", "12:true", "13:true", "14:true", "15:true", "16:true", "17:true", "18:true", "19:true", "20:true", "21:true", "22:true", "23:true", "24:true");
                for (String table : List.of("v1_archive_datasets", "v1_archive_processing_jobs",
                        "v1_archive_processing_events", "storage_classification_policies",
                        "v1_archive_maintenance_tasks")) {
                    assertThat(fresh.hasTable(table)).as(table).isTrue();
                }
                assertThat(fresh.hasTable("datasets")).isFalse();
            }
        }

        @Test
        void everyInstantIsTimestamptz() throws SQLException {
            List<String> columns;
            try (TemporarySchema fresh = TemporarySchema.create()) {
                fresh.migrate();
                columns = strings("SELECT table_name || '.' || column_name || ' ' || data_type"
                        + " FROM information_schema.columns WHERE table_schema = '" + fresh.name() + "'"
                        + " AND (data_type LIKE 'timestamp%' OR column_name LIKE '%\\_at')"
                        + " AND table_name <> 'flyway_schema_history'");
            }

            // 12 in the V1 tables, 15 in the v2 identity and platform tables (V4, V5), 13 in the catalog,
            // formats and maintenance tables (V6 to V8), 8 in the job tables (V10), 4 in the lineage and
            // ingestion tables (V12, V13), 3 in the quality tables (V14), 3 in the pipeline tables (V16), 2 in the run steps (V17), 5 in the schedules (V18),
            // 2 in the exports (V19), 2 in the audit log (V20), 1 in the overview events (V21), 3 in the V1
            // import tables (V22).
            assertThat(columns).hasSize(73).allSatisfy(c -> assertThat(c).endsWith("timestamp with time zone"));
        }

        @Test
        void theOneActiveJobIndexHasTheApprovedPredicate() throws SQLException {
            assertThat(strings("SELECT indexdef FROM pg_indexes WHERE schemaname = '" + schema.name()
                            + "' AND indexname = 'one_active_job_per_dataset'"))
                    .singleElement()
                    .asString()
                    .contains("UNIQUE INDEX", "(dataset_id)", "'PENDING'", "'VALIDATING'", "'CLASSIFYING'",
                            "'STORING'", "'QUARANTINING'")
                    .doesNotContain("'COMPLETED'", "'FAILED'");
        }
    }

    @Nested
    class ClassificationPolicies {

        @Test
        void acceptsARevisionWithOrderedThresholds() {
            assertAccepted("classification_policies", policy(1_000_001, 0, 1));
        }

        @Test
        void rejectsInvalidRevisionsAndThresholds() throws SQLException {
            assertRejected(CHECK, "classification_policies_revision_positive",
                    "classification_policies", policy(0, 10, 100));
            assertRejected(CHECK, "classification_policies_hot_not_negative",
                    "classification_policies", policy(1_000_002, -1, 100));
            assertRejected(CHECK, "classification_policies_warm_above_hot",
                    "classification_policies", policy(1_000_003, 100, 100));
            assertRejected(CHECK, "classification_policies_warm_above_hot",
                    "classification_policies", policy(1_000_004, 100, 99));

            insert("classification_policies", policy(1_000_005, 10, 100));
            assertRejected(UNIQUE, "classification_policies_revision_unique",
                    "classification_policies", policy(1_000_005, 20, 200));
        }

        @Test
        void revisionsAreImmutable() throws SQLException {
            Row policy = policy(1_000_006, 10, 100);
            insert("classification_policies", policy);

            assertSqlState(IMMUTABLE, "UPDATE classification_policies SET hot_max_bytes = 11 WHERE policy_id = '"
                    + policy.get("policy_id") + "'");
            assertSqlState(IMMUTABLE, "DELETE FROM classification_policies WHERE policy_id = '"
                    + policy.get("policy_id") + "'");
            assertSqlState(IMMUTABLE, "TRUNCATE classification_policies CASCADE");
            assertThat(strings("SELECT hot_max_bytes::text FROM classification_policies WHERE policy_id = '"
                    + policy.get("policy_id") + "'")).containsExactly("10");
        }
    }

    @Nested
    class Datasets {

        @Test
        void acceptsEveryLegalCombination() {
            assertAccepted("datasets", initialized());
            assertAccepted("datasets", uploading());
            assertAccepted("datasets", staged());
            assertAccepted("datasets", recoveryRequired());
            assertAccepted("datasets", stored());
            assertAccepted("datasets", quarantined());
            assertAccepted("datasets", quarantined().with("disposition", "EXPIRED"));
            assertAccepted("datasets", initialized().with("original_filename", ""));
            assertAccepted("datasets", initialized().with("original_filename", "x".repeat(1024)));
        }

        @Test
        void rejectsUnknownOrOutOfRangeValues() throws SQLException {
            assertRejected(CHECK, "datasets_upload_state_known", "datasets", initialized().with("upload_state", "DONE"));
            assertRejected(CHECK, "datasets_disposition_known", "datasets", stored().with("disposition", "EXPIRING"));
            assertRejected(CHECK, "datasets_storage_tier_known", "datasets", stored().with("storage_tier", "hot"));
            assertRejected(CHECK, "datasets_declared_size_not_negative", "datasets",
                    initialized().with("declared_size_bytes", -1L));
            assertRejected(CHECK, "datasets_size_not_negative", "datasets", staged().with("size_bytes", -1L));
            assertRejected(CHECK, "datasets_sha256_format", "datasets", staged().with("sha256", SHA.toUpperCase()));
            assertRejected(CHECK, "datasets_sha256_format", "datasets", staged().with("sha256", SHA.substring(1)));
            assertRejected(CHECK, "datasets_original_filename_length", "datasets",
                    initialized().with("original_filename", "x".repeat(1025)));
            assertRejected(NOT_NULL, "upload_state", "datasets", initialized().with("upload_state", null));
            assertRejected(NOT_NULL, "created_at", "datasets", initialized().with("created_at", null));
        }

        @Test
        void aReferenceIsAProviderAndAKeyTogether() throws SQLException {
            assertRejected(CHECK, "datasets_staged_reference_pair", "datasets", staged().with("staged_provider", null));
            assertRejected(CHECK, "datasets_retained_reference_pair", "datasets",
                    stored().with("retained_object_key", null));
        }

        @Test
        void uploadStatesCarryTheirClaimAndMetadata() throws SQLException {
            assertRejected(CHECK, "datasets_initialized_has_no_claim", "datasets",
                    initialized().with("upload_attempt_id", UUID.randomUUID()));
            assertRejected(CHECK, "datasets_initialized_has_no_claim", "datasets",
                    initialized().with("upload_owner_run_id", UUID.randomUUID()));
            assertRejected(CHECK, "datasets_uploading_has_claim", "datasets",
                    uploading().with("upload_attempt_id", null));
            assertRejected(CHECK, "datasets_uploading_has_claim", "datasets",
                    uploading().with("upload_owner_run_id", null));
            assertRejected(CHECK, "datasets_recovery_names_attempt", "datasets",
                    recoveryRequired().with("upload_attempt_id", null));
            for (String column : List.of("staged_object_key", "safe_filename", "size_bytes", "sha256")) {
                Row row = staged().with(column, null);
                if (column.equals("staged_object_key")) {
                    row.with("staged_provider", null);
                }
                assertRejected(CHECK, "datasets_staged_has_metadata", "datasets", row);
            }
        }

        @Test
        void dispositionsCarryTheirOutcome() throws SQLException {
            assertRejected(CHECK, "datasets_outcome_needs_staged", "datasets",
                    stored().with("upload_state", "RECOVERY_REQUIRED").with("upload_attempt_id", UUID.randomUUID()));
            assertRejected(CHECK, "datasets_none_has_no_retained_object", "datasets",
                    staged().with("retained_provider", "local").with("retained_object_key", "hot/x/x.csv"));
            assertRejected(CHECK, "datasets_stored_has_retained_object", "datasets",
                    stored().with("retained_provider", null).with("retained_object_key", null));
            assertRejected(CHECK, "datasets_tier_only_when_stored", "datasets", stored().with("storage_tier", null));
            assertRejected(CHECK, "datasets_tier_only_when_stored", "datasets",
                    quarantined().with("storage_tier", "COLD"));
            assertRejected(CHECK, "datasets_quarantined_has_object_and_expiry", "datasets",
                    quarantined().with("quarantine_expires_at", null));
            assertRejected(CHECK, "datasets_quarantined_has_object_and_expiry", "datasets",
                    quarantined().with("retained_provider", null).with("retained_object_key", null));
            assertRejected(CHECK, "datasets_expired_keeps_expiry", "datasets",
                    quarantined().with("disposition", "EXPIRED").with("quarantine_expires_at", null));
        }
    }

    @Nested
    class ProcessingJobs {

        @Test
        void acceptsAJobWithFullProvenance() throws SQLException {
            Row dataset = insert("datasets", staged());
            Row policy = insert("classification_policies", policy(2_000_001, 10, 100));

            assertAccepted("processing_jobs", job(dataset, "STORING")
                    .with("policy_id", policy.get("policy_id"))
                    .with("classified_size_bytes", 42L)
                    .with("storage_tier", "HOT")
                    .with("classified_at", NOW));
        }

        @Test
        void rejectsUnknownStatesOrphansAndPartialProvenance() throws SQLException {
            Row dataset = insert("datasets", staged());

            assertRejected(CHECK, "processing_jobs_state_known", "processing_jobs", job(dataset, "RUNNING"));
            assertRejected(FOREIGN_KEY, "processing_jobs_dataset_fk", "processing_jobs",
                    job(staged(), "PENDING"));
            assertRejected(FOREIGN_KEY, "processing_jobs_policy_fk", "processing_jobs", job(dataset, "STORING")
                    .with("policy_id", UUID.randomUUID())
                    .with("classified_size_bytes", 1L)
                    .with("storage_tier", "HOT")
                    .with("classified_at", NOW));
            assertRejected(CHECK, "processing_jobs_provenance_complete", "processing_jobs",
                    job(dataset, "CLASSIFYING").with("storage_tier", "HOT"));
            assertRejected(CHECK, "processing_jobs_safe_diagnostic_length", "processing_jobs",
                    job(dataset, "PENDING").with("safe_diagnostic", "x".repeat(1001)));
            assertRejected(NOT_NULL, "owner_run_id", "processing_jobs", job(dataset, "PENDING").with("owner_run_id", null));
        }

        @Test
        void onlyTerminalJobsHaveAFinishTime() throws SQLException {
            Row dataset = insert("datasets", staged());

            assertRejected(CHECK, "processing_jobs_finished_when_terminal", "processing_jobs",
                    job(dataset, "COMPLETED").with("finished_at", null));
            assertRejected(CHECK, "processing_jobs_finished_when_terminal", "processing_jobs",
                    job(dataset, "VALIDATING").with("finished_at", NOW));
        }

        @Test
        void onlyAFailedJobCanBlockRetry() throws SQLException {
            Row dataset = insert("datasets", staged());

            assertRejected(CHECK, "processing_jobs_retry_blocked_only_failed", "processing_jobs",
                    job(dataset, "COMPLETED").with("retry_blocked", true));
            assertAccepted("processing_jobs", job(dataset, "FAILED").with("retry_blocked", true));
        }

        @Test
        void atMostOneActiveJobPerDataset() throws SQLException {
            Row dataset = insert("datasets", staged());
            Row first = insert("processing_jobs", job(dataset, "PENDING"));

            for (String active : List.of("PENDING", "VALIDATING", "CLASSIFYING", "STORING", "QUARANTINING")) {
                assertRejected(UNIQUE, "one_active_job_per_dataset", "processing_jobs", job(dataset, active));
            }
            assertAccepted("processing_jobs", job(dataset, "FAILED"));
            assertAccepted("processing_jobs", job(dataset, "COMPLETED"));

            execute("UPDATE processing_jobs SET state = 'FAILED', finished_at = now() WHERE job_id = '"
                    + first.get("job_id") + "'");
            assertAccepted("processing_jobs", job(dataset, "PENDING"));

            Row other = insert("datasets", staged());
            assertAccepted("processing_jobs", job(other, "PENDING"));
        }
    }

    @Nested
    class ProcessingEvents {

        @Test
        void acceptsUploadAndJobEventsInOrder() throws SQLException {
            Row dataset = insert("datasets", staged());
            Row job = insert("processing_jobs", job(dataset, "VALIDATING"));

            Row upload = insert("processing_events", event(dataset, null));
            Row transition = insert("processing_events", event(dataset, job).with("payload", "{\"state\":\"VALIDATING\"}"));

            List<String> order = strings("SELECT event_id::text FROM processing_events WHERE dataset_id = '"
                    + dataset.get("dataset_id") + "' ORDER BY event_sequence");
            assertThat(order).containsExactly(upload.get("event_id").toString(), transition.get("event_id").toString());
        }

        @Test
        void anEventsJobMustBelongToTheSameDataset() throws SQLException {
            Row dataset = insert("datasets", staged());
            Row otherDataset = insert("datasets", staged());
            Row otherJob = insert("processing_jobs", job(otherDataset, "PENDING"));

            assertRejected(FOREIGN_KEY, "processing_events_job_fk", "processing_events", event(dataset, otherJob));
            assertRejected(FOREIGN_KEY, "processing_events_dataset_fk", "processing_events", event(staged(), null));
        }

        @Test
        void rejectsMalformedTypesAndPayloads() throws SQLException {
            Row dataset = insert("datasets", staged());

            assertRejected(CHECK, "processing_events_type_format", "processing_events",
                    event(dataset, null).with("event_type", "upload staged"));
            assertRejected(CHECK, "processing_events_payload_object", "processing_events",
                    event(dataset, null).with("payload", "[1,2]"));
            assertRejected(CHECK, "processing_events_payload_size", "processing_events",
                    event(dataset, null).with("payload", "{\"x\":\"" + "y".repeat(16_400) + "\"}"));
        }

        @Test
        void eventsAreAppendOnly() throws SQLException {
            Row dataset = insert("datasets", staged());
            Row event = insert("processing_events", event(dataset, null));

            assertSqlState(IMMUTABLE, "UPDATE processing_events SET event_type = 'CHANGED' WHERE event_id = '"
                    + event.get("event_id") + "'");
            assertSqlState(IMMUTABLE, "DELETE FROM processing_events WHERE event_id = '" + event.get("event_id") + "'");
            assertSqlState(IMMUTABLE, "TRUNCATE processing_events");
            assertThat(strings("SELECT event_type FROM processing_events WHERE event_id = '"
                    + event.get("event_id") + "'")).containsExactly("UPLOAD_STAGED");
        }
    }

    @Nested
    class MaintenanceTasks {

        @Test
        void atMostOneOpenTaskPerDatasetAndType() throws SQLException {
            Row dataset = insert("datasets", stored());
            Row first = insert("maintenance_tasks", task(dataset, "STAGING_CLEANUP", "PENDING"));

            for (String open : List.of("PENDING", "RETRY_PENDING", "BLOCKED")) {
                assertRejected(UNIQUE, "one_open_task_per_dataset_and_type", "maintenance_tasks",
                        task(dataset, "STAGING_CLEANUP", open));
            }
            assertAccepted("maintenance_tasks", task(dataset, "QUARANTINE_EXPIRY", "PENDING"));
            assertAccepted("maintenance_tasks", task(dataset, "STAGING_CLEANUP", "COMPLETED"));

            execute("UPDATE maintenance_tasks SET state = 'COMPLETED' WHERE task_id = '" + first.get("task_id") + "'");
            assertAccepted("maintenance_tasks", task(dataset, "STAGING_CLEANUP", "PENDING"));
        }

        @Test
        void rejectsUnknownValuesAndUnownedClaims() throws SQLException {
            Row dataset = insert("datasets", stored());

            assertRejected(CHECK, "maintenance_tasks_type_known", "maintenance_tasks",
                    task(dataset, "RECONCILE", "PENDING"));
            assertRejected(CHECK, "maintenance_tasks_state_known", "maintenance_tasks",
                    task(dataset, "STAGING_CLEANUP", "FAILED"));
            assertRejected(CHECK, "maintenance_tasks_running_has_owner", "maintenance_tasks",
                    task(dataset, "STAGING_CLEANUP", "RUNNING").with("owner_run_id", null));
            assertRejected(CHECK, "maintenance_tasks_expected_sha256_format", "maintenance_tasks",
                    task(dataset, "STAGING_CLEANUP", "PENDING").with("expected_sha256", "abc"));
            assertRejected(CHECK, "maintenance_tasks_attempt_count_not_negative", "maintenance_tasks",
                    task(dataset, "STAGING_CLEANUP", "PENDING").with("attempt_count", -1));
            assertRejected(FOREIGN_KEY, "maintenance_tasks_dataset_fk", "maintenance_tasks",
                    task(stored(), "STAGING_CLEANUP", "PENDING"));
            assertRejected(NOT_NULL, "target_object_key", "maintenance_tasks",
                    task(dataset, "STAGING_CLEANUP", "PENDING").with("target_object_key", null));

            assertAccepted("maintenance_tasks", task(dataset, "STAGING_CLEANUP", "RUNNING"));
        }
    }

    // ---- Rows -------------------------------------------------------------------------------

    /** Column values for one row, in insertion order. A {@code null} value inserts SQL NULL. */
    private static final class Row extends LinkedHashMap<String, Object> {
        Row with(String column, Object value) {
            put(column, value);
            return this;
        }
    }

    private static Row initialized() {
        UUID id = UUID.randomUUID();
        return new Row()
                .with("dataset_id", id)
                .with("original_filename", "sales.csv")
                .with("declared_size_bytes", 1_234L)
                .with("upload_state", "INITIALIZED")
                .with("created_at", NOW)
                .with("updated_at", NOW);
    }

    private static Row uploading() {
        return initialized()
                .with("upload_state", "UPLOADING")
                .with("upload_attempt_id", UUID.randomUUID())
                .with("upload_owner_run_id", UUID.randomUUID());
    }

    private static Row recoveryRequired() {
        return uploading().with("upload_state", "RECOVERY_REQUIRED");
    }

    private static Row staged() {
        Row row = uploading().with("upload_state", "STAGED");
        return row.with("staged_provider", "local")
                .with("staged_object_key", "staging/" + row.get("dataset_id") + "/" + row.get("upload_attempt_id") + ".csv")
                .with("safe_filename", "sales.csv")
                .with("size_bytes", 1_234L)
                .with("sha256", SHA);
    }

    private static Row stored() {
        Row row = staged();
        return row.with("disposition", "STORED")
                .with("storage_tier", "HOT")
                .with("retained_provider", "local")
                .with("retained_object_key", "hot/" + row.get("dataset_id") + "/" + row.get("dataset_id") + ".csv");
    }

    private static Row quarantined() {
        Row row = staged();
        return row.with("disposition", "QUARANTINED")
                .with("retained_provider", "local")
                .with("retained_object_key", "quarantine/" + row.get("dataset_id") + "/" + row.get("dataset_id") + ".csv")
                .with("quarantine_expires_at", NOW.plusSeconds(7 * 24 * 3600));
    }

    private static Row policy(int revision, long hot, long warm) {
        return new Row()
                .with("policy_id", UUID.randomUUID())
                .with("revision", revision)
                .with("hot_max_bytes", hot)
                .with("warm_max_bytes", warm)
                .with("created_at", NOW);
    }

    private static Row job(Row dataset, String state) {
        boolean terminal = state.equals("COMPLETED") || state.equals("FAILED");
        return new Row()
                .with("job_id", UUID.randomUUID())
                .with("dataset_id", dataset.get("dataset_id"))
                .with("state", state)
                .with("owner_run_id", UUID.randomUUID())
                .with("created_at", NOW)
                .with("updated_at", NOW)
                .with("finished_at", terminal ? NOW : null);
    }

    private static Row event(Row dataset, Row job) {
        return new Row()
                .with("event_id", UUID.randomUUID())
                .with("dataset_id", dataset.get("dataset_id"))
                .with("job_id", job == null ? null : job.get("job_id"))
                .with("event_type", "UPLOAD_STAGED")
                .with("occurred_at", NOW);
    }

    private static Row task(Row dataset, String type, String state) {
        return new Row()
                .with("task_id", UUID.randomUUID())
                .with("dataset_id", dataset.get("dataset_id"))
                .with("task_type", type)
                .with("state", state)
                .with("target_provider", "local")
                .with("target_object_key", "staging/" + dataset.get("dataset_id") + "/a.csv")
                .with("expected_sha256", SHA)
                .with("due_at", NOW)
                .with("owner_run_id", UUID.randomUUID())
                .with("created_at", NOW)
                .with("updated_at", NOW);
    }

    // ---- SQL --------------------------------------------------------------------------------

    private Row insert(String table, Row row) throws SQLException {
        List<String> columns = new ArrayList<>(row.keySet());
        List<String> placeholders = columns.stream().map(c -> c.equals("payload") ? "?::jsonb" : "?").toList();
        String sql = "INSERT INTO " + table + " (" + String.join(", ", columns) + ") VALUES ("
                + String.join(", ", placeholders) + ")";
        try (PreparedStatement statement = db.prepareStatement(sql)) {
            int index = 1;
            for (Map.Entry<String, Object> column : row.entrySet()) {
                Object value = column.getValue();
                statement.setObject(index++, value instanceof Instant instant ? instant.atOffset(ZoneOffset.UTC) : value);
            }
            statement.executeUpdate();
        }
        return row;
    }

    private void assertAccepted(String table, Row row) {
        assertThatCode(() -> insert(table, row)).as("insert into %s", table).doesNotThrowAnyException();
    }

    private void assertRejected(String sqlState, String constraint, String table, Row row) {
        assertThatThrownBy(() -> insert(table, row))
                .as("%s should be rejected by %s", table, constraint)
                .isInstanceOfSatisfying(SQLException.class, e -> {
                    assertThat(e.getSQLState()).isEqualTo(sqlState);
                    assertThat(e.getMessage()).contains(constraint);
                });
    }

    private void assertSqlState(String sqlState, String sql) {
        assertThatThrownBy(() -> execute(sql))
                .isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo(sqlState));
    }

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
