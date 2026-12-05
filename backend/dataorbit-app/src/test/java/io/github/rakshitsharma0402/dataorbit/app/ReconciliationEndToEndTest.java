package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

import io.github.rakshitsharma0402.dataorbit.configuration.PolicyRevision;
import io.github.rakshitsharma0402.dataorbit.status.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.status.ClassificationProvenance;
import io.github.rakshitsharma0402.dataorbit.status.JobClaim;
import io.github.rakshitsharma0402.dataorbit.status.JobCommands;
import io.github.rakshitsharma0402.dataorbit.status.JobConflictException;
import io.github.rakshitsharma0402.dataorbit.status.JobState;
import io.github.rakshitsharma0402.dataorbit.status.ObjectLocation;
import io.github.rakshitsharma0402.dataorbit.status.RetentionTier;
import io.github.rakshitsharma0402.dataorbit.status.StagedUpload;
import io.github.rakshitsharma0402.dataorbit.status.UploadClaim;
import io.github.rakshitsharma0402.dataorbit.status.UploadCommands;
import io.github.rakshitsharma0402.dataorbit.status.VerifiedCopy;
import io.github.rakshitsharma0402.dataorbit.storage.api.QuarantineRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageTier;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedTransferRequest;
import io.github.rakshitsharma0402.dataorbit.workflow.MaintenanceService;

/**
 * Startup reconciliation and controlled manual retry against the real application, PostgreSQL and a
 * real storage root (handbook chapters 18 and 29, JOB-02). Each drill drives a job to the exact point
 * of interruption through the application's own commands and Storage, then restarts the application
 * on the same schema and root: the new process has a new run ID, and the old run's claim is what a
 * crashed process would have left. Every drill checks bytes and SHA-256, dataset and job states, run
 * owners, events and outstanding tasks, not only an HTTP code.
 */
class ReconciliationEndToEndTest {

    private static final byte[] VALID = "id,name,amount\n1,Ada,12.50\n2,Grace,7.25\n".getBytes(StandardCharsets.UTF_8);
    private static final byte[] INVALID = "id,name\n1,\"unterminated\n".getBytes(StandardCharsets.UTF_8);

    @Test
    void interruptedBeforeTheClaim_aStagedDatasetIsUntouchedAndExecutesAfterRestart() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("sales.csv", VALID);
            Path staged = stagedFile(api, id);

            api.restart();

            assertThat(sha256(staged)).isEqualTo(sha256(VALID));
            assertThat(jobs(api, id)).isEmpty();
            assertThat(api.execute(id.toString()).body()).contains("\"state\":\"COMPLETED\"");
            assertThat(disposition(api, id)).isEqualTo("STORED");
        }
    }

    @Test
    void interruptedDuringValidation_theJobFailsWithStagingKeptAndARetryCreatesANewJob() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("sales.csv", VALID);
            Path staged = stagedFile(api, id);
            JobClaim old = claim(api, id);
            commands(api).advance(old, JobState.PENDING, JobState.VALIDATING);

            api.restart();

            assertThat(sha256(staged)).isEqualTo(sha256(VALID));
            assertThat(jobs(api, id)).containsExactly(old.jobId() + "|FAILED|" + runId(api).value() + "|false");
            assertThat(events(api, id)).endsWith("JOB_VALIDATING", "JOB_RECONCILING", "JOB_FAILED");
            assertThat(disposition(api, id)).isEqualTo("NONE");
            assertThat(tasks(api, id)).isEmpty();
            assertStaleOwnerFenced(api, old);

            String retried = api.post("/api/v1/datasets/" + id + "/retry").body();

            assertThat(retried).contains("\"state\":\"COMPLETED\"").doesNotContain(old.jobId().toString());
            assertThat(jobs(api, id)).hasSize(2).first().asString().startsWith(old.jobId() + "|FAILED");
            assertThat(disposition(api, id)).isEqualTo("STORED");
            assertThat(sha256(api.root.resolve("hot/" + id + "/" + id + ".csv"))).isEqualTo(sha256(VALID));
            assertThat(api.get("/api/v1/datasets/" + id + "/jobs").body()).contains(old.jobId().toString());
        }
    }

    @Test
    void job02_aVerifiedCopyWithoutItsFinalCommitIsRecoveredFromEvidence() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("sales.csv", VALID);
            Path staged = stagedFile(api, id);
            JobClaim old = storingClaim(api, id);
            copyToHot(api, id);

            api.restart();

            assertThat(jobs(api, id)).containsExactly(old.jobId() + "|COMPLETED|" + runId(api).value() + "|false");
            assertThat(disposition(api, id)).isEqualTo("STORED");
            assertThat(events(api, id)).endsWith("JOB_STORING", "JOB_RECONCILING", "JOB_COMPLETED");
            assertThat(sha256(staged)).as("source preserved").isEqualTo(sha256(VALID));
            assertThat(tasks(api, id)).containsExactly("STAGING_CLEANUP|PENDING");
            assertThat(api.getBytes("/api/v1/datasets/" + id + "/download").body()).isEqualTo(VALID);
            assertStaleOwnerFenced(api, old);

            maintenance(api).runDue();
            assertThat(Files.exists(staged)).as("cleaned only after the recovered commit").isFalse();
            assertThat(tasks(api, id)).containsExactly("STAGING_CLEANUP|COMPLETED");
        }
    }

    @Test
    void job02_aVerifiedQuarantineCopyWithoutItsFinalCommitIsRecoveredWithAFreshExpiry() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("broken.csv", INVALID);
            JobClaim old = claim(api, id);
            commands(api).advance(old, JobState.PENDING, JobState.VALIDATING);
            commands(api).advance(old, JobState.VALIDATING, JobState.QUARANTINING);
            StagedUpload facts = facts(api, id);
            storage(api).quarantine(new QuarantineRequest(id, reference(facts.location()), facts.sha256()));

            api.restart();

            assertThat(jobs(api, id)).singleElement().asString().contains("|COMPLETED|");
            assertThat(disposition(api, id)).isEqualTo("QUARANTINED");
            assertThat(tasks(api, id)).containsExactly("QUARANTINE_EXPIRY|PENDING", "STAGING_CLEANUP|PENDING");
            assertThat(sha256(api.root.resolve("quarantine/" + id + "/" + id + ".csv"))).isEqualTo(sha256(INVALID));
        }
    }

    @Test
    void interruptedWhileStoringWithNoCopy_theJobFailsAndMayBeRetried() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("sales.csv", VALID);
            Path staged = stagedFile(api, id);
            JobClaim old = storingClaim(api, id);

            api.restart();

            assertThat(jobs(api, id)).singleElement().asString().endsWith("|FAILED|" + runId(api).value() + "|false");
            assertThat(sha256(staged)).isEqualTo(sha256(VALID));
            assertThat(api.get("/api/v1/datasets/" + id + "/status").body()).contains("\"jobState\":\"FAILED\"");
            assertStaleOwnerFenced(api, old);

            assertThat(api.post("/api/v1/datasets/" + id + "/retry").body()).contains("\"state\":\"COMPLETED\"");
            assertThat(disposition(api, id)).isEqualTo("STORED");
        }
    }

    @Test
    void aCopyThatAnEarlierJobMayHaveMadeIsNeverAttributedToTheInterruptedRetry() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("sales.csv", VALID);
            // An earlier job copied the file, then failed before its commit; a retry was then interrupted.
            JobClaim earlier = storingClaim(api, id);
            copyToHot(api, id);
            commands(api).fail(earlier, JobState.STORING, "injected commit failure");
            JobClaim retry = new JobClaim(id, UUID.randomUUID(), runId(api));
            commands(api).claimRetry(retry);
            commands(api).advance(retry, JobState.PENDING, JobState.VALIDATING);
            commands(api).advance(retry, JobState.VALIDATING, JobState.CLASSIFYING);
            commands(api).recordClassification(retry, new ClassificationProvenance(
                    api.app.getBean(PolicyRevision.class).policyId(), VALID.length, RetentionTier.HOT));

            api.restart();

            assertThat(jobs(api, id)).hasSize(2).allSatisfy(job -> assertThat(job).contains("|FAILED|").endsWith("|false"));
            assertThat(disposition(api, id)).isEqualTo("NONE");
            assertThat(sha256(api.root.resolve("hot/" + id + "/" + id + ".csv"))).isEqualTo(sha256(VALID));

            assertThat(api.post("/api/v1/datasets/" + id + "/retry").body()).contains("\"state\":\"COMPLETED\"");
            assertThat(disposition(api, id)).isEqualTo("STORED");
            assertThat(jobs(api, id)).hasSize(3);
        }
    }

    @Test
    void ambiguousEvidence_aMismatchedDestinationBlocksRetryAndKeepsEveryObject() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("sales.csv", VALID);
            Path staged = stagedFile(api, id);
            storingClaim(api, id);
            copyToHot(api, id);
            Path hot = api.root.resolve("hot/" + id + "/" + id + ".csv");
            byte[] other = "something else".getBytes(StandardCharsets.UTF_8);
            Files.write(hot, other);

            api.restart();

            assertThat(jobs(api, id)).singleElement().asString().endsWith("|FAILED|" + runId(api).value() + "|true");
            assertThat(disposition(api, id)).isEqualTo("NONE");
            assertThat(sha256(staged)).isEqualTo(sha256(VALID));
            assertThat(Files.readAllBytes(hot)).isEqualTo(other);
            assertThat(tasks(api, id)).isEmpty();
            var retry = api.post("/api/v1/datasets/" + id + "/retry");
            assertThat(retry.statusCode()).isEqualTo(409);
            assertThat(retry.body()).contains("PROCESSING_CONFLICT");
            assertThat(jobs(api, id)).hasSize(1);
        }
    }

    @Test
    void ambiguousEvidence_aDamagedStagedSourceBlocksRecoveryEvenWithAGoodCopy() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("sales.csv", VALID);
            Path staged = stagedFile(api, id);
            storingClaim(api, id);
            copyToHot(api, id);
            Files.write(staged, "damaged".getBytes(StandardCharsets.UTF_8));

            api.restart();

            assertThat(jobs(api, id)).singleElement().asString().endsWith("|true");
            assertThat(disposition(api, id)).isEqualTo("NONE");
            assertThat(sha256(api.root.resolve("hot/" + id + "/" + id + ".csv"))).isEqualTo(sha256(VALID));
            assertThat(Files.readAllBytes(staged)).isEqualTo("damaged".getBytes(StandardCharsets.UTF_8));
        }
    }

    @Test
    void afterTheFinalCommitBeforeCleanup_theCompletedJobStaysCompletedAndMaintenanceCleansUp() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("sales.csv", VALID);
            Path staged = stagedFile(api, id);
            api.execute(id.toString());
            String before = jobs(api, id).getFirst();

            api.restart();

            assertThat(jobs(api, id)).containsExactly(before);
            assertThat(events(api, id)).doesNotContain("JOB_RECONCILING");
            assertThat(tasks(api, id)).containsExactly("STAGING_CLEANUP|PENDING");
            assertThat(sha256(staged)).isEqualTo(sha256(VALID));

            maintenance(api).runDue();

            assertThat(Files.exists(staged)).isFalse();
            assertThat(jobs(api, id).getFirst()).contains("|COMPLETED|");
            assertThat(sha256(api.root.resolve("hot/" + id + "/" + id + ".csv"))).isEqualTo(sha256(VALID));
        }
    }

    @Test
    void anInterruptedUploadIsMarkedRecoveryRequiredWithItsAttemptKept() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.initialize("sales.csv", VALID.length);
            UUID attempt = UUID.randomUUID();
            api.app.getBean(UploadCommands.class).claim(new UploadClaim(id, attempt, runId(api)));

            api.restart();

            assertThat(jdbc(api).sql("SELECT upload_state || '|' || upload_attempt_id FROM datasets WHERE dataset_id = :id")
                    .param("id", id).query(String.class).single()).isEqualTo("RECOVERY_REQUIRED|" + attempt);
            assertThat(events(api, id)).last().isEqualTo("UPLOAD_RECOVERY_REQUIRED");
        }
    }

    @Test
    void retryIsRefusedUnlessEveryEarlierJobFailed() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID never = api.staged("sales.csv", VALID);
            UUID done = api.staged("done.csv", VALID);
            api.execute(done.toString());

            assertThat(api.post("/api/v1/datasets/" + never + "/retry").statusCode()).isEqualTo(409);
            assertThat(api.post("/api/v1/datasets/" + done + "/retry").statusCode()).isEqualTo(409);
            assertThat(api.post("/api/v1/datasets/" + UUID.randomUUID() + "/retry").statusCode()).isEqualTo(404);
            assertThat(api.post("/api/v1/datasets/not-a-uuid/retry").statusCode()).isEqualTo(400);
            assertThat(jobs(api, never)).isEmpty();
            assertThat(jobs(api, done)).hasSize(1);
        }
    }

    @Test
    void ofConcurrentRetriesExactlyOneClaimsANewJob() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("sales.csv", VALID);
            JobClaim first = claim(api, id);
            commands(api).fail(first, JobState.PENDING, "injected");
            int racers = 8;
            java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(racers);
            List<java.util.concurrent.Future<Boolean>> results = new java.util.ArrayList<>();
            try {
                for (int i = 0; i < racers; i++) {
                    results.add(pool.submit(() -> {
                        go.await();
                        try {
                            commands(api).claimRetry(new JobClaim(id, UUID.randomUUID(), runId(api)));
                            return true;
                        } catch (JobConflictException refused) {
                            return false;
                        }
                    }));
                }
                go.countDown();
                int won = 0;
                for (var result : results) {
                    won += result.get(30, java.util.concurrent.TimeUnit.SECONDS) ? 1 : 0;
                }

                assertThat(won).isEqualTo(1);
                assertThat(jobs(api, id)).hasSize(2).last().asString().contains("|PENDING|");
            } finally {
                pool.shutdownNow();
            }
        }
    }

    // --- helpers -------------------------------------------------------------------------------

    /** A job claimed and moved to STORING (HOT) by the running application, as Execute would. */
    private static JobClaim storingClaim(UploadApi api, UUID id) {
        JobClaim claim = claim(api, id);
        commands(api).advance(claim, JobState.PENDING, JobState.VALIDATING);
        commands(api).advance(claim, JobState.VALIDATING, JobState.CLASSIFYING);
        commands(api).recordClassification(claim, new ClassificationProvenance(
                api.app.getBean(PolicyRevision.class).policyId(), VALID.length, RetentionTier.HOT));
        return claim;
    }

    private static JobClaim claim(UploadApi api, UUID id) {
        JobClaim claim = new JobClaim(id, UUID.randomUUID(), runId(api));
        commands(api).claim(claim);
        return claim;
    }

    private static void copyToHot(UploadApi api, UUID id) throws Exception {
        StagedUpload facts = facts(api, id);
        storage(api).transfer(new VerifiedTransferRequest(id, reference(facts.location()), StorageTier.HOT, facts.sha256()));
    }

    /** The old run's claim can change nothing after the restart. */
    private static void assertStaleOwnerFenced(UploadApi api, JobClaim old) {
        StagedUpload facts = facts(api, old.datasetId());
        VerifiedCopy copy = new VerifiedCopy(
                new ObjectLocation("local", "hot/" + old.datasetId() + "/" + old.datasetId() + ".csv"),
                facts.sizeBytes(), facts.sha256());
        List<String> before = jobs(api, old.datasetId());
        for (JobState from : List.of(JobState.VALIDATING, JobState.STORING)) {
            assertThatThrownBy(() -> commands(api).fail(old, from, "stale")).isInstanceOf(JobConflictException.class);
        }
        assertThatThrownBy(() -> commands(api).commitStored(old, copy)).isInstanceOf(JobConflictException.class);
        assertThat(jobs(api, old.datasetId())).isEqualTo(before);
    }

    private static JobCommands commands(UploadApi api) {
        return api.app.getBean(JobCommands.class);
    }

    private static StorageService storage(UploadApi api) {
        return api.app.getBean(StorageService.class);
    }

    private static MaintenanceService maintenance(UploadApi api) {
        return api.app.getBean(MaintenanceService.class);
    }

    private static ApplicationRunId runId(UploadApi api) {
        return api.app.getBean(ApplicationRunId.class);
    }

    private static JdbcClient jdbc(UploadApi api) {
        return api.app.getBean(JdbcClient.class);
    }

    private static StagedUpload facts(UploadApi api, UUID id) {
        return api.app.getBean(UploadCommands.class).find(id).orElseThrow().staged();
    }

    private static Path stagedFile(UploadApi api, UUID id) {
        return api.root.resolve(facts(api, id).location().objectKey());
    }

    private static StorageReference reference(ObjectLocation location) {
        return new StorageReference(location.provider(), location.objectKey());
    }

    private static String disposition(UploadApi api, UUID id) {
        return jdbc(api).sql("SELECT disposition FROM datasets WHERE dataset_id = :id").param("id", id)
                .query(String.class).single();
    }

    /** job id | state | run owner | retry blocked, oldest first. */
    private static List<String> jobs(UploadApi api, UUID id) {
        return jdbc(api).sql("SELECT job_id || '|' || state || '|' || owner_run_id || '|' || retry_blocked"
                        + " FROM processing_jobs WHERE dataset_id = :id ORDER BY created_at, job_id")
                .param("id", id).query(String.class).list();
    }

    private static List<String> events(UploadApi api, UUID id) {
        return jdbc(api).sql("SELECT event_type FROM processing_events WHERE dataset_id = :id ORDER BY event_sequence")
                .param("id", id).query(String.class).list();
    }

    private static List<String> tasks(UploadApi api, UUID id) {
        return jdbc(api).sql("SELECT task_type || '|' || state FROM maintenance_tasks WHERE dataset_id = :id ORDER BY task_type")
                .param("id", id).query(String.class).list();
    }

    private static String sha256(Path file) throws Exception {
        return sha256(Files.readAllBytes(file));
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
