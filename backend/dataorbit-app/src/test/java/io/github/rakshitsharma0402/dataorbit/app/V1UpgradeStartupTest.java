package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.rakshitsharma0402.dataorbit.configuration.InvalidStartupSettingException;
import io.github.rakshitsharma0402.dataorbit.configuration.V1BackupSet;
import io.github.rakshitsharma0402.dataorbit.execution.application.JobEngine;
import io.github.rakshitsharma0402.dataorbit.ingestion.application.V1ImportVerificationException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Starting v2 on a V1 database (specification 07, section 5): the backup set is checked before Flyway
 * runs, the migration runs in one transaction, every stored object a migrated request depends on is
 * inspected before the application serves, and the schema backfill job then records the schemas.
 */
class V1UpgradeStartupTest {

    private static final String DATASET = "d0000001-0000-4000-8000-000000000000";
    private static final String JOB = "a0000001-0000-4000-8000-000000000000";
    private static final String POLICY = "b0000001-0000-4000-8000-000000000000";
    private static final String RUN = "f0000001-0000-4000-8000-000000000000";
    private static final String ATTEMPT = "90000001-0000-4000-8000-000000000000";
    private static final String KEY = "hot/" + DATASET + "/" + DATASET + ".csv";
    private static final byte[] CSV = "id,name\n1,Ada\n2,Grace\n".getBytes(StandardCharsets.UTF_8);

    @TempDir
    Path root;

    @TempDir
    Path backup;

    @Test
    void aV1DatabaseWithoutABackupSetIsNotMigrated() throws Exception {
        try (TemporarySchema schema = v1Installation()) {
            assertThatThrownBy(() -> start(schema))
                    .hasRootCauseInstanceOf(InvalidStartupSettingException.class)
                    .rootCause()
                    .satisfies(cause -> assertThat(((InvalidStartupSettingException) cause).setting())
                            .isEqualTo(V1BackupSet.SETTING));

            assertThat(schema.appliedMigrations()).containsExactly("1:true", "2:true", "3:true");
        }
    }

    @Test
    void aBackupSetOfAnotherStateIsRefused() throws Exception {
        try (TemporarySchema schema = v1Installation()) {
            backupSet("3", "STORED=1", 2);

            assertThatThrownBy(() -> start(schema, V1BackupSet.SETTING + "=" + backup))
                    .hasRootCauseInstanceOf(InvalidStartupSettingException.class)
                    .hasStackTraceContaining("files_in_storage_root differs");

            Files.writeString(backup.resolve("storage.tar"), "changed");
            assertThatThrownBy(() -> start(schema, V1BackupSet.SETTING + "=" + backup))
                    .hasStackTraceContaining("storage.tar of the backup set does not match");

            assertThat(schema.appliedMigrations()).containsExactly("1:true", "2:true", "3:true");
        }
    }

    @Test
    void aMatchingBackupSetMigratesVerifiesAndBackfillsTheSchema() throws Exception {
        try (TemporarySchema schema = v1Installation()) {
            backupSet("3", "STORED=1", 1);

            try (ConfigurableApplicationContext context = start(schema, V1BackupSet.SETTING + "=" + backup)) {
                assertThat(schema.appliedMigrations()).hasSize(24);
                assertThat(strings(schema, "SELECT verified_objects || ' ' || (verified_at IS NOT NULL)"
                        + " FROM ingestion_v1_migration")).containsExactly("1 true");

                context.getBean(JobEngine.class).runAvailable();

                assertThat(strings(schema, "SELECT state FROM execution_jobs WHERE kind = 'SCHEMA_BACKFILL'"))
                        .containsExactly("SUCCEEDED");
                assertThat(strings(schema, "SELECT f.fingerprint IS NOT NULL FROM catalog_asset_versions v"
                        + " JOIN formats_schemas f ON f.schema_id = v.schema_id")).containsExactly("t");
            }
            // The next start neither needs the backup set nor verifies again.
            try (ConfigurableApplicationContext again = start(schema)) {
                assertThat(strings(schema, "SELECT count(*) FROM ingestion_v1_migration")).containsExactly("1");
            }
        }
    }

    @Test
    void aChangedStoredObjectStopsStartupAndChangesNothing() throws Exception {
        try (TemporarySchema schema = v1Installation()) {
            backupSet("3", "STORED=1", 1);
            Path stored = root.resolve(KEY);
            Files.write(stored, "id,name\n1,Eve\n".getBytes(StandardCharsets.UTF_8));

            assertThatThrownBy(() -> start(schema, V1BackupSet.SETTING + "=" + backup))
                    .isInstanceOf(V1ImportVerificationException.class)
                    .hasMessageContaining("1 of 1 stored objects")
                    .hasMessageContaining("request " + DATASET);
            assertThat(strings(schema, "SELECT count(*) FROM ingestion_v1_migration WHERE verified_at IS NULL"))
                    .containsExactly("1");
            assertThat(Files.readString(stored)).isEqualTo("id,name\n1,Eve\n");

            // With the original bytes back, the next start verifies and serves.
            Files.write(stored, CSV);
            try (ConfigurableApplicationContext context = start(schema)) {
                assertThat(strings(schema, "SELECT verified_objects FROM ingestion_v1_migration"))
                        .containsExactly("1");
            }
        }
    }

    @Test
    void aPendingTaskWhoseObjectIsGoneStopsStartup() throws Exception {
        try (TemporarySchema schema = v1Installation()) {
            try (Connection connection = schema.connection(); Statement statement = connection.createStatement()) {
                statement.execute("INSERT INTO maintenance_tasks (task_id, dataset_id, task_type, state, target_provider,"
                        + " target_object_key, expected_sha256, due_at, created_at, updated_at) VALUES"
                        + " ('c0000001-0000-4000-8000-000000000000', '" + DATASET + "', 'STAGING_CLEANUP', 'PENDING',"
                        + " 'local', 'staging/" + DATASET + "/" + ATTEMPT + ".csv', '" + sha256(CSV) + "', now(), now(), now())");
            }
            backupSet("3", "STORED=1", 1);

            assertThatThrownBy(() -> start(schema, V1BackupSet.SETTING + "=" + backup))
                    .isInstanceOf(V1ImportVerificationException.class)
                    .hasMessageContaining("1 of 2 stored objects")
                    .hasMessageContaining("task c0000001-0000-4000-8000-000000000000: its object is MISSING");

            Path staged = root.resolve("staging/" + DATASET + "/" + ATTEMPT + ".csv");
            Files.createDirectories(staged.getParent());
            Files.write(staged, CSV);
            try (ConfigurableApplicationContext context = start(schema)) {
                assertThat(strings(schema, "SELECT verified_objects FROM ingestion_v1_migration")).containsExactly("2");
            }
        }
    }

    // ---- A V1 1.0.0 installation: one stored dataset ----------------------------------------

    private TemporarySchema v1Installation() throws Exception {
        TemporarySchema schema = TemporarySchema.create();
        schema.migrateTo("3");
        Path stored = root.resolve(KEY);
        Files.createDirectories(stored.getParent());
        Files.write(stored, CSV);
        String sha = sha256(CSV);
        try (Connection connection = schema.connection(); Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO classification_policies VALUES ('" + POLICY + "', 1, 1000000, 100000000,"
                    + " now());"
                    + "INSERT INTO datasets (dataset_id, original_filename, declared_size_bytes, upload_state,"
                    + " upload_attempt_id, upload_owner_run_id, staged_provider, staged_object_key, safe_filename,"
                    + " size_bytes, sha256, disposition, storage_tier, retained_provider, retained_object_key,"
                    + " created_at, updated_at) VALUES ('" + DATASET + "', 'people.csv', " + CSV.length + ", 'STAGED', '"
                    + ATTEMPT + "', '" + RUN + "', 'local', 'staging/" + DATASET + "/" + ATTEMPT + ".csv', 'people.csv', "
                    + CSV.length + ", '" + sha + "', 'STORED', 'HOT', 'local', '" + KEY + "', now(), now());"
                    + "INSERT INTO processing_jobs (job_id, dataset_id, state, owner_run_id, policy_id,"
                    + " classified_size_bytes, storage_tier, classified_at, created_at, updated_at, finished_at)"
                    + " VALUES ('" + JOB + "', '" + DATASET + "', 'COMPLETED', '" + RUN + "', '" + POLICY + "', "
                    + CSV.length + ", 'HOT', now(), now(), now(), now())");
        }
        return schema;
    }

    /** A backup set as scripts/backup.sh writes it, with the given manifest facts. */
    private void backupSet(String flywayVersion, String datasets, long files) throws Exception {
        Files.writeString(backup.resolve("database.dump"), "dump");
        Files.writeString(backup.resolve("storage.tar"), "tar");
        Files.writeString(backup.resolve("manifest.txt"), "DataOrbit backup\n"
                + "flyway_version: " + flywayVersion + "\n"
                + "datasets_by_disposition: " + datasets + "\n"
                + "files_in_storage_root: " + files + "\n");
        StringBuilder sums = new StringBuilder();
        for (String file : List.of("database.dump", "storage.tar", "manifest.txt")) {
            sums.append(sha256(Files.readAllBytes(backup.resolve(file)))).append("  ").append(file).append('\n');
        }
        Files.writeString(backup.resolve("SHA256SUMS"), sums);
    }

    private ConfigurableApplicationContext start(TemporarySchema schema, String... extra) {
        String[] settings = Stream.of(schema.flywaySettings(),
                        new String[] {"dataorbit.storage.root=" + root, "dataorbit.jobs.enabled=false"}, extra)
                .flatMap(Stream::of)
                .toArray(String[]::new);
        return TestApplication.start(settings);
    }

    private static List<String> strings(TemporarySchema schema, String sql) throws SQLException {
        try (Connection connection = schema.connection(); Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery(sql)) {
            List<String> values = new ArrayList<>();
            while (rows.next()) {
                values.add(rows.getString(1));
            }
            return values;
        }
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
