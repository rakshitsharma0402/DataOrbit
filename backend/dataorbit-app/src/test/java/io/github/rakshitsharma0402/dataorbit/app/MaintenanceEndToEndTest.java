package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import io.github.rakshitsharma0402.dataorbit.status.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.status.MaintenanceConflictException;
import io.github.rakshitsharma0402.dataorbit.status.MaintenanceTask;
import io.github.rakshitsharma0402.dataorbit.status.UploadCommands;
import io.github.rakshitsharma0402.dataorbit.workflow.MaintenanceReport;
import io.github.rakshitsharma0402.dataorbit.workflow.MaintenanceService;

/**
 * Durable maintenance against the real application, PostgreSQL and a real storage root: staging
 * cleanup after a committed outcome, quarantine expiry, and the interrupted-removal and
 * missing-object cases (MNT-01, MNT-02). Each test runs maintenance directly, so the evidence is
 * read after a known pass. Passing time is simulated by moving the persisted expiry and due time
 * into the past, never by the age of a file.
 */
class MaintenanceEndToEndTest {

    private static final byte[] VALID = "id,name,amount\n1,Ada,12.50\n2,Grace,7.25\n".getBytes(StandardCharsets.UTF_8);
    private static final byte[] INVALID = "id,name\n1,\"unterminated\n".getBytes(StandardCharsets.UTF_8);

    @Test
    void stagingCleanupRemovesTheSourceAfterAStoredResultAndKeepsTheJobCompleted() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("sales.csv", VALID);
            api.execute(id.toString());
            Path staged = stagedFile(api, id);

            MaintenanceReport report = maintenance(api).runDue();

            assertThat(report.completed()).isEqualTo(1);
            assertThat(Files.exists(staged)).isFalse();
            assertThat(Files.readAllBytes(api.root.resolve("hot/" + id + "/" + id + ".csv"))).isEqualTo(VALID);
            assertThat(tasks(api, id)).containsExactly("STAGING_CLEANUP|COMPLETED");
            assertThat(api.get("/api/v1/datasets/" + id + "/status").body())
                    .contains("\"jobState\":\"COMPLETED\"", "\"disposition\":\"STORED\"", "\"cleanupPending\":false");
            assertThat(api.getBytes("/api/v1/datasets/" + id + "/download").body()).isEqualTo(VALID);
            assertThat(lastEvent(api, id)).isEqualTo("STAGING_CLEANED");
            assertThat(maintenance(api).runDue().total()).as("nothing left to do").isZero();
        }
    }

    @Test
    void aRetainedCopyThatNoLongerMatchesBlocksCleanupAndKeepsTheSource() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("sales.csv", VALID);
            api.execute(id.toString());
            Path staged = stagedFile(api, id);
            Files.write(api.root.resolve("hot/" + id + "/" + id + ".csv"), "tampered".getBytes(StandardCharsets.UTF_8));

            assertThat(maintenance(api).runDue().blocked()).isEqualTo(1);

            assertThat(Files.readAllBytes(staged)).isEqualTo(VALID);
            assertThat(tasks(api, id)).containsExactly("STAGING_CLEANUP|BLOCKED");
            assertThat(api.get("/api/v1/datasets/" + id + "/status").body())
                    .contains("\"jobState\":\"COMPLETED\"", "\"cleanupPending\":true");
        }
    }

    @Test
    void mnt01_aQuarantinedFileStaysUntilItsPersistedExpiry() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("broken.csv", INVALID);
            api.execute(id.toString());

            maintenance(api).runDue();

            assertThat(tasks(api, id)).containsExactly("QUARANTINE_EXPIRY|PENDING", "STAGING_CLEANUP|COMPLETED");
            assertThat(Files.readAllBytes(quarantineFile(api, id))).isEqualTo(INVALID);
            assertThat(disposition(api, id)).isEqualTo("QUARANTINED");
        }
    }

    @Test
    void mnt01_anExpiredQuarantineIsRemovedAndTheDatasetExpiresWhileItsJobStaysCompleted() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("broken.csv", INVALID);
            api.execute(id.toString());
            maintenance(api).runDue();
            expireNow(api, id);

            assertThat(maintenance(api).runDue().completed()).isEqualTo(1);

            assertThat(Files.exists(quarantineFile(api, id))).isFalse();
            assertThat(disposition(api, id)).isEqualTo("EXPIRED");
            assertThat(tasks(api, id)).containsExactly("QUARANTINE_EXPIRY|COMPLETED", "STAGING_CLEANUP|COMPLETED");
            assertThat(api.get("/api/v1/datasets/" + id + "/status").body())
                    .contains("\"disposition\":\"EXPIRED\"", "\"jobState\":\"COMPLETED\"");
            assertThat(api.get("/api/v1/datasets/" + id + "/jobs").body()).contains("\"state\":\"COMPLETED\"");
            assertThat(lastEvent(api, id)).isEqualTo("QUARANTINE_EXPIRED");
            assertThat(api.get("/api/v1/datasets/" + id + "/download").statusCode()).isEqualTo(409);
        }
    }

    @Test
    void mnt02_aRemovalInterruptedBeforeItsCommitIsFinishedFromEvidence() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("broken.csv", INVALID);
            api.execute(id.toString());
            maintenance(api).runDue();
            expireNow(api, id);
            // An earlier run claimed the expiry, removed the object, then crashed before recording it.
            jdbc(api).sql("UPDATE maintenance_tasks SET state = 'RUNNING', owner_run_id = :earlier, attempt_count = 1"
                            + " WHERE dataset_id = :id AND task_type = 'QUARANTINE_EXPIRY'")
                    .param("earlier", UUID.randomUUID()).param("id", id).update();
            Files.delete(quarantineFile(api, id));

            assertThat(maintenance(api).runDue().completed()).isEqualTo(1);

            assertThat(disposition(api, id)).isEqualTo("EXPIRED");
            assertThat(tasks(api, id)).containsExactly("QUARANTINE_EXPIRY|COMPLETED", "STAGING_CLEANUP|COMPLETED");
        }
    }

    @Test
    void mnt02_aQuarantineObjectMissingWithoutRecordedRemovalIsNeverMarkedExpired() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("broken.csv", INVALID);
            api.execute(id.toString());
            maintenance(api).runDue();
            expireNow(api, id);
            Files.delete(quarantineFile(api, id));

            assertThat(maintenance(api).runDue().blocked()).isEqualTo(1);

            assertThat(disposition(api, id)).isEqualTo("QUARANTINED");
            assertThat(tasks(api, id)).containsExactly("QUARANTINE_EXPIRY|BLOCKED", "STAGING_CLEANUP|COMPLETED");
            assertThat(lastEvent(api, id)).isEqualTo("MAINTENANCE_BLOCKED");
        }
    }

    @Test
    void anExpiredQuarantineWithAnotherChecksumIsKept() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("broken.csv", INVALID);
            api.execute(id.toString());
            maintenance(api).runDue();
            expireNow(api, id);
            Files.write(quarantineFile(api, id), "replaced".getBytes(StandardCharsets.UTF_8));

            assertThat(maintenance(api).runDue().blocked()).isEqualTo(1);

            assertThat(Files.readAllBytes(quarantineFile(api, id))).isEqualTo("replaced".getBytes(StandardCharsets.UTF_8));
            assertThat(disposition(api, id)).isEqualTo("QUARANTINED");
        }
    }

    @Test
    void concurrentRunnersNeverClaimTheSameTask() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            for (int i = 0; i < 12; i++) {
                UUID id = api.staged("sales" + i + ".csv", VALID);
                api.execute(id.toString());
            }
            JdbcMaintenanceCommands commands =
                    new JdbcMaintenanceCommands(jdbc(api), api.app.getBean(TransactionTemplate.class));
            int runners = 6;
            CountDownLatch go = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(runners);
            List<Future<List<MaintenanceTask>>> claims = new ArrayList<>();
            try {
                for (int i = 0; i < runners; i++) {
                    ApplicationRunId runner = ApplicationRunId.random();
                    claims.add(pool.submit(() -> {
                        go.await();
                        return commands.claimDue(runner, java.time.Instant.now(), 5);
                    }));
                }
                go.countDown();
                List<UUID> claimed = new ArrayList<>();
                for (Future<List<MaintenanceTask>> claim : claims) {
                    claim.get(30, TimeUnit.SECONDS).forEach(task -> claimed.add(task.taskId()));
                }

                assertThat(claimed).hasSize(12).doesNotHaveDuplicates();
            } finally {
                pool.shutdownNow();
            }
        }
    }

    @Test
    void aStaleOwnerCannotRecordAnOutcome() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("sales.csv", VALID);
            api.execute(id.toString());
            JdbcMaintenanceCommands commands =
                    new JdbcMaintenanceCommands(jdbc(api), api.app.getBean(TransactionTemplate.class));
            MaintenanceTask task = commands.claimDue(ApplicationRunId.random(), java.time.Instant.now(), 5).getFirst();
            ApplicationRunId newRun = ApplicationRunId.random();
            List<MaintenanceTask> taken = commands.reclaimInterrupted(newRun, java.time.Instant.now());

            assertThat(taken).singleElement().satisfies(t -> {
                assertThat(t.resumed()).isTrue();
                assertThat(t.owner()).isEqualTo(newRun);
                assertThat(t.attemptCount()).isEqualTo(2);
            });
            for (Runnable stale : List.<Runnable>of(
                    () -> commands.completeStagingCleanup(task, java.time.Instant.now()),
                    () -> commands.block(task, "stale", java.time.Instant.now()))) {
                org.assertj.core.api.Assertions.assertThatThrownBy(stale::run)
                        .isInstanceOf(MaintenanceConflictException.class);
            }
            assertThat(Set.copyOf(tasks(api, id))).containsExactly("STAGING_CLEANUP|RUNNING");
        }
    }

    @Test
    void whenEnabledTheSchedulerRunsMaintenanceInTheBackground() throws Exception {
        try (UploadApi api = UploadApi.start("--dataorbit.maintenance.enabled=true",
                "--dataorbit.maintenance.interval=200ms")) {
            UUID id = api.staged("sales.csv", VALID);
            Path staged = stagedFile(api, id);
            api.execute(id.toString());

            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!tasks(api, id).equals(List.of("STAGING_CLEANUP|COMPLETED"))) {
                assertThat(System.nanoTime()).as("cleanup within 10 s").isLessThan(deadline);
                Thread.sleep(50);
            }

            assertThat(Files.exists(staged)).isFalse();
        }
    }

    private static MaintenanceService maintenance(UploadApi api) {
        return api.app.getBean(MaintenanceService.class);
    }

    private static JdbcClient jdbc(UploadApi api) {
        return api.app.getBean(JdbcClient.class);
    }

    /** Moves the persisted expiry, and the expiry task's due time, one second into the past. */
    private static void expireNow(UploadApi api, UUID id) {
        jdbc(api).sql("UPDATE datasets SET quarantine_expires_at = now() - interval '1 second' WHERE dataset_id = :id")
                .param("id", id).update();
        jdbc(api).sql("UPDATE maintenance_tasks SET due_at = now() - interval '1 second'"
                        + " WHERE dataset_id = :id AND task_type = 'QUARANTINE_EXPIRY'")
                .param("id", id).update();
    }

    private static Path stagedFile(UploadApi api, UUID id) {
        return api.root.resolve(api.app.getBean(UploadCommands.class).find(id).orElseThrow().staged().location().objectKey());
    }

    private static Path quarantineFile(UploadApi api, UUID id) {
        return api.root.resolve("quarantine/" + id + "/" + id + ".csv");
    }

    private static String disposition(UploadApi api, UUID id) {
        return jdbc(api).sql("SELECT disposition FROM datasets WHERE dataset_id = :id").param("id", id)
                .query(String.class).single();
    }

    private static List<String> tasks(UploadApi api, UUID id) {
        return jdbc(api).sql("SELECT task_type || '|' || state FROM maintenance_tasks WHERE dataset_id = :id ORDER BY task_type")
                .param("id", id).query(String.class).list();
    }

    private static String lastEvent(UploadApi api, UUID id) {
        return jdbc(api).sql("SELECT event_type FROM processing_events WHERE dataset_id = :id"
                        + " ORDER BY event_sequence DESC LIMIT 1")
                .param("id", id).query(String.class).single();
    }
}
