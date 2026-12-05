package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.github.rakshitsharma0402.dataorbit.status.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.status.DatasetNotFoundException;
import io.github.rakshitsharma0402.dataorbit.status.JobClaim;
import io.github.rakshitsharma0402.dataorbit.status.JobConflictException;
import io.github.rakshitsharma0402.dataorbit.status.JobState;
import io.github.rakshitsharma0402.dataorbit.status.NewDataset;
import io.github.rakshitsharma0402.dataorbit.status.ObjectLocation;
import io.github.rakshitsharma0402.dataorbit.status.ProcessingJob;
import io.github.rakshitsharma0402.dataorbit.status.StagedUpload;
import io.github.rakshitsharma0402.dataorbit.status.UploadClaim;

/** The job commands against real PostgreSQL, on a migrated temporary schema, with a fixed clock. */
class JdbcJobCommandsTest {

    private static final Instant NOW = Instant.parse("2026-12-05T10:00:00.123456Z");
    private static final ApplicationRunId RUN = ApplicationRunId.random();
    private static final String SHA = "0f".repeat(32);

    private TemporarySchema schema;
    private DataSource dataSource;
    private JdbcClient jdbc;
    private JdbcUploadCommands uploads;
    private JdbcJobCommands jobs;

    @BeforeEach
    void migrate() throws SQLException {
        schema = TemporarySchema.create();
        schema.migrate();
        dataSource = schema.dataSource();
        jdbc = JdbcClient.create(dataSource);
        uploads = new JdbcUploadCommands(jdbc, transaction(), clock());
        jobs = jobs();
    }

    @AfterEach
    void drop() throws SQLException {
        schema.close();
    }

    @Test
    void aClaimCreatesAPendingJobOwnedByTheRunWithItsEvent() {
        UUID id = staged();
        JobClaim claim = claimFor(id);

        jobs.claim(claim);

        ProcessingJob job = jobs.find(claim.jobId()).orElseThrow();
        assertThat(job.state()).isEqualTo(JobState.PENDING);
        assertThat(job.claim()).isEqualTo(claim);
        assertThat(job.safeDiagnostic()).isNull();
        assertThat(job.finishedAt()).isNull();
        assertThat(job.createdAt()).isEqualTo(NOW).isEqualTo(job.updatedAt());
        assertThat(jobEvents(claim)).containsExactly("JOB_CLAIMED {\"ownerRunId\": \"" + RUN + "\"}");
    }

    @Test
    void onlyAStagedDatasetCanBeClaimed() {
        UUID initialized = initialized();
        UUID uploading = initialized();
        uploads.claim(new UploadClaim(uploading, UUID.randomUUID(), RUN));
        UUID recoveryRequired = initialized();
        UploadClaim recovering = new UploadClaim(recoveryRequired, UUID.randomUUID(), RUN);
        uploads.claim(recovering);
        uploads.markRecoveryRequired(recovering);

        for (UUID id : List.of(initialized, uploading, recoveryRequired)) {
            assertConflict(() -> jobs.claim(claimFor(id)));
        }
        assertThat(jobCount()).isZero();
    }

    @Test
    void aDatasetWithADispositionCannotBeClaimed() {
        UUID id = staged();
        jdbc.sql("""
                UPDATE datasets SET disposition = 'STORED', storage_tier = 'HOT',
                                    retained_provider = 'local', retained_object_key = 'hot/x/x.csv'
                WHERE dataset_id = :id""").param("id", id).update();

        assertConflict(() -> jobs.claim(claimFor(id)));
        assertThat(jobCount()).isZero();
    }

    @Test
    void anUnknownDatasetIsNotFound() {
        JobClaim claim = claimFor(UUID.randomUUID());

        assertThatThrownBy(() -> jobs.claim(claim)).isInstanceOf(DatasetNotFoundException.class);
        assertThatThrownBy(() -> jobs.advance(claim, JobState.PENDING, JobState.VALIDATING))
                .isInstanceOf(DatasetNotFoundException.class);
        assertThatThrownBy(() -> jobs.fail(claim, JobState.PENDING, "Processing failed."))
                .isInstanceOf(DatasetNotFoundException.class);
        assertThat(jobs.find(claim.jobId())).isEmpty();
        assertThat(jdbc.sql("SELECT count(*) FROM processing_events WHERE job_id IS NOT NULL")
                .query(Long.class).single()).isZero();
    }

    @Test
    void job01_concurrentClaimsForOneDatasetCreateExactlyOneJob() throws Exception {
        UUID id = staged();
        int contenders = 16;
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(contenders);
        List<JobClaim> claims = new ArrayList<>();
        List<Future<Boolean>> outcomes = new ArrayList<>();
        try {
            for (int i = 0; i < contenders; i++) {
                JobClaim claim = new JobClaim(id, UUID.randomUUID(), ApplicationRunId.random());
                JdbcJobCommands own = jobs();
                claims.add(claim);
                outcomes.add(pool.submit(() -> {
                    go.await();
                    try {
                        own.claim(claim);
                        return true;
                    } catch (JobConflictException conflict) {
                        return false;
                    }
                }));
            }
            go.countDown();
            List<JobClaim> winners = new ArrayList<>();
            for (int i = 0; i < contenders; i++) {
                if (outcomes.get(i).get(30, TimeUnit.SECONDS)) {
                    winners.add(claims.get(i));
                }
            }

            assertThat(winners).hasSize(1);
            assertThat(jobCount()).isEqualTo(1);
            assertThat(jobs.find(winners.getFirst().jobId()).orElseThrow().claim()).isEqualTo(winners.getFirst());
            assertThat(jdbc.sql("SELECT count(*) FROM processing_events WHERE event_type = 'JOB_CLAIMED'")
                    .query(Long.class).single()).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void job01_aSecondExecuteWhileAJobIsActiveIsAConflict() {
        UUID id = staged();
        JobClaim first = claimFor(id);
        jobs.claim(first);
        jobs.advance(first, JobState.PENDING, JobState.VALIDATING);

        assertConflict(() -> jobs.claim(claimFor(id)));
        assertThat(jobCount()).isEqualTo(1);
    }

    @Test
    void aDatasetWhoseJobFailedIsNotClaimedAgainByExecute() {
        UUID id = staged();
        JobClaim first = claimFor(id);
        jobs.claim(first);
        jobs.fail(first, JobState.PENDING, "Processing failed.");

        assertConflict(() -> jobs.claim(claimFor(id)));
        assertThat(jobCount()).isEqualTo(1);
    }

    @Test
    void aJobAdvancesThroughTheValidBranchWithOneEventPerStep() {
        UUID id = staged();
        JobClaim claim = claimFor(id);
        jobs.claim(claim);

        jobs.advance(claim, JobState.PENDING, JobState.VALIDATING);
        jobs.advance(claim, JobState.VALIDATING, JobState.CLASSIFYING);
        jobs.advance(claim, JobState.CLASSIFYING, JobState.STORING);

        assertThat(jobs.find(claim.jobId()).orElseThrow().state()).isEqualTo(JobState.STORING);
        assertThat(jobEvents(claim)).containsExactly(
                "JOB_CLAIMED {\"ownerRunId\": \"" + RUN + "\"}",
                "JOB_VALIDATING {\"from\": \"PENDING\"}",
                "JOB_CLASSIFYING {\"from\": \"VALIDATING\"}",
                "JOB_STORING {\"from\": \"CLASSIFYING\"}");
    }

    @Test
    void aJobAdvancesIntoTheInvalidBranch() {
        UUID id = staged();
        JobClaim claim = claimFor(id);
        jobs.claim(claim);
        jobs.advance(claim, JobState.PENDING, JobState.VALIDATING);

        jobs.advance(claim, JobState.VALIDATING, JobState.QUARANTINING);

        assertThat(jobs.find(claim.jobId()).orElseThrow().state()).isEqualTo(JobState.QUARANTINING);
    }

    @Test
    void illegalTransitionsAreRefusedBeforeAnySql() {
        UUID id = staged();
        JobClaim claim = claimFor(id);
        jobs.claim(claim);

        for (JobState to : List.of(JobState.CLASSIFYING, JobState.STORING, JobState.QUARANTINING,
                JobState.COMPLETED, JobState.FAILED, JobState.PENDING)) {
            assertThatThrownBy(() -> jobs.advance(claim, JobState.PENDING, to))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> jobs.fail(claim, JobState.FAILED, "Processing failed."))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jobs.fail(claim, JobState.COMPLETED, "Processing failed."))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(jobs.find(claim.jobId()).orElseThrow().state()).isEqualTo(JobState.PENDING);
        assertThat(jobEvents(claim)).hasSize(1);
    }

    @Test
    void aStaleOwnerAWrongStateOrAnotherJobChangesNothing() {
        UUID id = staged();
        JobClaim claim = claimFor(id);
        jobs.claim(claim);
        jobs.advance(claim, JobState.PENDING, JobState.VALIDATING);
        JobClaim otherRun = new JobClaim(id, claim.jobId(), ApplicationRunId.random());
        JobClaim otherJob = new JobClaim(id, UUID.randomUUID(), RUN);
        JobClaim otherDataset = new JobClaim(staged(), claim.jobId(), RUN);
        ProcessingJob before = jobs.find(claim.jobId()).orElseThrow();
        List<String> eventsBefore = jobEvents(claim);

        for (JobClaim stale : List.of(otherRun, otherJob, otherDataset)) {
            assertConflict(() -> jobs.advance(stale, JobState.VALIDATING, JobState.CLASSIFYING));
            assertConflict(() -> jobs.fail(stale, JobState.VALIDATING, "Processing failed."));
        }
        assertConflict(() -> jobs.advance(claim, JobState.PENDING, JobState.VALIDATING));
        assertConflict(() -> jobs.fail(claim, JobState.CLASSIFYING, "Processing failed."));

        assertThat(jobs.find(claim.jobId())).contains(before);
        assertThat(jobEvents(claim)).isEqualTo(eventsBefore);
    }

    @Test
    void failRecordsTheDiagnosticAndFinishesTheJob() {
        UUID id = staged();
        JobClaim claim = claimFor(id);
        jobs.claim(claim);
        jobs.advance(claim, JobState.PENDING, JobState.VALIDATING);

        jobs.fail(claim, JobState.VALIDATING, "The staged file could not be read.");

        ProcessingJob job = jobs.find(claim.jobId()).orElseThrow();
        assertThat(job.state()).isEqualTo(JobState.FAILED);
        assertThat(job.safeDiagnostic()).isEqualTo("The staged file could not be read.");
        assertThat(job.finishedAt()).isEqualTo(NOW);
        assertThat(jobEvents(claim)).last().asString().isEqualTo("JOB_FAILED {\"from\": \"VALIDATING\"}");
        assertConflict(() -> jobs.advance(claim, JobState.VALIDATING, JobState.CLASSIFYING));
    }

    @Test
    void anUnsafeDiagnosticIsRefused() {
        UUID id = staged();
        JobClaim claim = claimFor(id);
        jobs.claim(claim);

        for (String bad : List.of("", "  ", "line\nbreak", "x".repeat(1001))) {
            assertThatThrownBy(() -> jobs.fail(claim, JobState.PENDING, bad))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(jobs.find(claim.jobId()).orElseThrow().state()).isEqualTo(JobState.PENDING);
    }

    @Test
    void db02_aStateChangeAndItsEventCommitTogetherOrNotAtAll() {
        UUID id = staged();
        JobClaim claim = claimFor(id);
        jdbc.sql("""
                CREATE FUNCTION fail_job_events() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF NEW.event_type IN ('JOB_VALIDATING', 'JOB_FAILED') THEN
                        RAISE EXCEPTION 'injected event failure';
                    END IF;
                    RETURN NEW;
                END $$""").update();
        jdbc.sql("CREATE TRIGGER fail_job_events BEFORE INSERT ON processing_events"
                + " FOR EACH ROW EXECUTE FUNCTION fail_job_events()").update();
        jobs.claim(claim);

        assertThatThrownBy(() -> jobs.advance(claim, JobState.PENDING, JobState.VALIDATING))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jobs.fail(claim, JobState.PENDING, "Processing failed."))
                .isInstanceOf(DataAccessException.class);

        ProcessingJob job = jobs.find(claim.jobId()).orElseThrow();
        assertThat(job.state()).isEqualTo(JobState.PENDING);
        assertThat(job.safeDiagnostic()).isNull();
        assertThat(jobEvents(claim)).containsExactly("JOB_CLAIMED {\"ownerRunId\": \"" + RUN + "\"}");
    }

    @Test
    void db02_aClaimWhoseEventFailsLeavesNoJob() {
        UUID id = staged();
        jdbc.sql("""
                CREATE FUNCTION fail_claim_events() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF NEW.event_type = 'JOB_CLAIMED' THEN RAISE EXCEPTION 'injected event failure'; END IF;
                    RETURN NEW;
                END $$""").update();
        jdbc.sql("CREATE TRIGGER fail_claim_events BEFORE INSERT ON processing_events"
                + " FOR EACH ROW EXECUTE FUNCTION fail_claim_events()").update();

        assertThatThrownBy(() -> jobs.claim(claimFor(id))).isInstanceOf(DataAccessException.class);

        assertThat(jobCount()).isZero();
    }

    private JdbcJobCommands jobs() {
        return new JdbcJobCommands(JdbcClient.create(dataSource), transaction(), clock());
    }

    private TransactionTemplate transaction() {
        return new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    }

    private static Clock clock() {
        return Clock.fixed(NOW, ZoneOffset.UTC);
    }

    private UUID initialized() {
        UUID id = UUID.randomUUID();
        uploads.createInitialized(new NewDataset(id, "sales.csv", 1_234));
        return id;
    }

    private UUID staged() {
        UUID id = initialized();
        UploadClaim upload = new UploadClaim(id, UUID.randomUUID(), RUN);
        uploads.claim(upload);
        uploads.commitStaged(upload, new StagedUpload(
                new ObjectLocation("local", "staging/" + id + "/" + upload.attemptId() + ".csv"),
                "sales.csv", 1_200, SHA));
        return id;
    }

    private static JobClaim claimFor(UUID datasetId) {
        return new JobClaim(datasetId, UUID.randomUUID(), RUN);
    }

    private long jobCount() {
        return jdbc.sql("SELECT count(*) FROM processing_jobs").query(Long.class).single();
    }

    private List<String> jobEvents(JobClaim claim) {
        return jdbc.sql("SELECT event_type || ' ' || payload::text FROM processing_events"
                        + " WHERE job_id = :jobId ORDER BY event_sequence")
                .param("jobId", claim.jobId())
                .query(String.class)
                .list();
    }

    private static void assertConflict(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOf(JobConflictException.class);
    }
}
