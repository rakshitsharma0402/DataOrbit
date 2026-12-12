package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.rakshitsharma0402.dataorbit.execution.api.AttemptState;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobAttemptView;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobErrors;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobEventView;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobException;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobHandler;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobKind;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobOutcome;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobProgressListener;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobRun;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobSettings;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobState;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobView;
import io.github.rakshitsharma0402.dataorbit.execution.api.NewJob;
import io.github.rakshitsharma0402.dataorbit.execution.api.Reconciliation;
import io.github.rakshitsharma0402.dataorbit.execution.api.StopReason;
import io.github.rakshitsharma0402.dataorbit.execution.application.JobEngine;
import io.github.rakshitsharma0402.dataorbit.execution.application.JobRepository;
import io.github.rakshitsharma0402.dataorbit.execution.application.JobRepository.Claimed;
import io.github.rakshitsharma0402.dataorbit.execution.application.JobRepository.Ending;
import io.github.rakshitsharma0402.dataorbit.execution.application.JobService;
import io.github.rakshitsharma0402.dataorbit.execution.infrastructure.JdbcJobRepository;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessControl;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.CorrelationId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Permission;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import io.github.rakshitsharma0402.dataorbit.kernel.infrastructure.JdbcOutbox;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Durable jobs on real PostgreSQL (#107; specification 04): fenced transitions, one active job per
 * subject, retries with backoff, timeouts, cooperative cancellation, a cancel racing a finalize,
 * startup reconciliation after a restart, and the review actions.
 */
class DurableJobsTest {

    private TemporarySchema schema;
    private JdbcClient jdbc;
    private TransactionTemplate transactions;
    private JdbcJobRepository repository;
    private MutableClock clock;
    private WorkspaceId workspace;
    private WorkspaceContext context;
    private final TestHandler handler = new TestHandler();
    private final ApplicationRunId run = ApplicationRunId.random();
    private JobEngine engine;
    private JobService jobs;

    @BeforeEach
    void setUp() throws Exception {
        schema = TemporarySchema.create();
        schema.migrate();
        DataSource dataSource = schema.dataSource();
        jdbc = JdbcClient.create(dataSource);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        repository = new JdbcJobRepository(jdbc);
        clock = new MutableClock(Instant.parse("2026-12-12T12:00:00Z"));
        workspace = new WorkspaceId(jdbc.sql("SELECT workspace_id FROM identity_workspaces WHERE is_default")
                .query(UUID.class).single());
        context = WorkspaceContext.system(workspace, CorrelationId.random());
        engine = engine(run, JobSettings.defaults());
        jobs = service(engine);
    }

    @AfterEach
    void tearDown() throws Exception {
        schema.close();
    }

    private JobEngine engine(ApplicationRunId owner, JobSettings settings) {
        return new JobEngine(repository, new JdbcOutbox(jdbc, JsonMapper.builder().build()), () -> List.of(handler),
                owner, transactions, clock, settings, () -> JobProgressListener.NONE);
    }

    private JobService service(JobEngine jobEngine) {
        return new JobService(repository, jobEngine, ALLOW_ALL, transactions, clock, id -> { });
    }

    private JobId create() {
        return create(UUID.randomUUID());
    }

    private JobId create(UUID subject) {
        return transactions.execute(status -> jobs.create(context, new NewJob(workspace, JobKind.INGESTION, subject,
                Map.of("format", "csv"))));
    }

    private JobView job(JobId id) {
        return jobs.find(context, id);
    }

    private List<String> history(JobId id) {
        return jobs.events(context, id, 0, 100).stream().map(JobEventView::type).toList();
    }

    // --- Happy path and history ---------------------------------------------------------------

    @Test
    void aJobRunsThroughItsStepsAndCommitsItsFactsWithTheSucceededTransition() {
        JobId id = create();
        handler.behaviour = run -> {
            assertThat(run.step("VALIDATING")).isTrue();
            assertThat(run.step("STORING")).isTrue();
            return JobOutcome.succeeded(() -> jdbc.sql("UPDATE execution_jobs SET progress_percent = 100"
                    + " WHERE job_id = :id").param("id", run.job().jobId().value()).update(), () -> true);
        };

        assertThat(engine.runAvailable()).isEqualTo(1);

        JobView done = job(id);
        assertThat(done.state()).isEqualTo(JobState.SUCCEEDED);
        assertThat(done.step()).isEqualTo("STORING");
        assertThat(done.finishedAt()).isNotNull();
        assertThat(history(id)).containsExactly("JOB_CREATED", "JOB_STARTED", "JOB_STEP_CHANGED", "JOB_STEP_CHANGED",
                "JOB_SUCCEEDED");
        assertThat(jobs.attempts(context, id)).singleElement()
                .satisfies(a -> assertThat(a.state()).isEqualTo(AttemptState.SUCCEEDED));
        assertThat(outboxTypes()).containsSubsequence("execution.job.created", "execution.job.started",
                "execution.job.succeeded");
    }

    @Test
    void jobHistoryIsAppendOnly() {
        JobId id = create();
        assertThatThrownBy(() -> jdbc.sql("UPDATE execution_job_events SET event_type = 'X' WHERE job_id = :id")
                .param("id", id.value()).update()).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM execution_job_events WHERE job_id = :id")
                .param("id", id.value()).update()).isInstanceOf(DataAccessException.class);
    }

    // --- One active job per subject ----------------------------------------------------------

    @Test
    void aSubjectHasAtMostOneActiveJob() {
        UUID subject = UUID.randomUUID();
        JobId first = create(subject);
        assertThatThrownBy(() -> create(subject)).isInstanceOf(JobException.class)
                .satisfies(e -> assertThat(((JobException) e).errorCode()).isEqualTo(JobErrors.JOB_CONFLICT));
        // The partial unique index enforces it even without the service.
        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO execution_jobs (job_id, workspace_id, kind, subject_id, state, max_attempts,
                        timeout_seconds, created_at, updated_at)
                VALUES (gen_random_uuid(), :w, 'INGESTION', :s, 'RECOVERY_REQUIRED', 1, 60, now(), now())
                """).param("w", workspace.value()).param("s", subject).update()).isInstanceOf(DataAccessException.class);

        handler.behaviour = run -> JobOutcome.failed("BROKEN", "Broken.", false);
        engine.runAvailable();
        assertThat(job(first).state()).isEqualTo(JobState.FAILED);
        assertThat(create(subject)).isNotEqualTo(first); // a failed job frees the slot (specification 04, 5.3)
    }

    // --- Fencing -----------------------------------------------------------------------------

    @Test
    void everyFencedUpdateWithAWrongJobAttemptOwnerOrStateChangesZeroRows() {
        JobId id = create();
        Claimed claimed = transactions.execute(status -> repository.claimNext(run, clock.instant())).orElseThrow();
        int attempt = claimed.attempt();
        Instant now = clock.instant();
        ApplicationRunId stranger = ApplicationRunId.random();
        JobId missing = JobId.random();
        Ending succeeded = new Ending(JobState.SUCCEEDED, AttemptState.SUCCEEDED, null, null, null, null);

        assertThat(repository.step(missing, attempt, run, "X", now)).isFalse();
        assertThat(repository.step(id, attempt + 1, run, "X", now)).isFalse();
        assertThat(repository.step(id, attempt, stranger, "X", now)).isFalse();
        assertThat(repository.finishRunning(missing, attempt, run, true, succeeded, now)).isFalse();
        assertThat(repository.finishRunning(id, attempt + 1, run, true, succeeded, now)).isFalse();
        assertThat(repository.finishRunning(id, attempt, stranger, true, succeeded, now)).isFalse();
        // Wrong state: a running job cannot be requeued, cancelled as waiting or reviewed.
        assertThat(repository.requeue(id, now)).isFalse();
        assertThat(repository.cancelWaiting(workspace, id, JobState.QUEUED, now)).isFalse();
        assertThat(repository.reviewRetry(workspace, id, now)).isFalse();
        assertThat(repository.reviewClose(workspace, id, now)).isFalse();
        assertThat(repository.finishInterrupted(id, attempt, succeeded, now)).isFalse();
        // Another workspace sees nothing.
        WorkspaceId other = new WorkspaceId(UUID.randomUUID());
        assertThat(repository.requestCancel(other, id, now)).isFalse();

        assertThat(repository.step(id, attempt, run, "OK", now)).isTrue();
        assertThat(repository.finishRunning(id, attempt, run, true, succeeded, now)).isTrue();
        // Terminal now: nothing moves it.
        assertThat(repository.step(id, attempt, run, "LATE", now)).isFalse();
        assertThat(repository.finishRunning(id, attempt, run, false, succeeded, now)).isFalse();
        assertThat(repository.requestCancel(workspace, id, now)).isFalse();
        assertThat(repository.find(id).orElseThrow().state()).isEqualTo(JobState.SUCCEEDED);
    }

    // --- Retries and timeouts ------------------------------------------------------------------

    @Test
    void retryableFailuresRetryWithBackoffUntilTheAttemptsAreUsedUp() {
        JobId id = create();
        AtomicInteger calls = new AtomicInteger();
        handler.behaviour = run -> {
            calls.incrementAndGet();
            return JobOutcome.failed("STORAGE_UNAVAILABLE", "Storage was unavailable.", true);
        };

        engine.runAvailable();
        JobView first = job(id);
        assertThat(first.state()).isEqualTo(JobState.RETRY_PENDING);
        assertThat(first.nextAttemptAt()).isEqualTo(clock.instant().plusSeconds(30));
        assertThat(engine.runAvailable()).isZero(); // not due yet: no safety from elapsed time, only the schedule

        clock.advance(Duration.ofSeconds(30));
        engine.runAvailable();
        assertThat(job(id).state()).isEqualTo(JobState.RETRY_PENDING);
        assertThat(job(id).nextAttemptAt()).isEqualTo(clock.instant().plusSeconds(60));

        clock.advance(Duration.ofSeconds(60));
        engine.runAvailable();
        JobView last = job(id);
        assertThat(last.state()).isEqualTo(JobState.FAILED);
        assertThat(last.failureCode()).isEqualTo("STORAGE_UNAVAILABLE");
        assertThat(calls).hasValue(3);
        assertThat(jobs.attempts(context, id)).extracting(JobAttemptView::state)
                .containsExactly(AttemptState.FAILED, AttemptState.FAILED, AttemptState.FAILED);
        assertThat(history(id)).containsSubsequence("JOB_RETRY_SCHEDULED", "JOB_REQUEUED", "JOB_RETRY_SCHEDULED",
                "JOB_REQUEUED", "JOB_FAILED");
    }

    @Test
    void retriesNeverCreateDuplicateRegisteredOutputs() {
        JobId id = create();
        Set<UUID> written = ConcurrentHashMap.newKeySet();
        List<UUID> registered = new ArrayList<>();
        AtomicInteger attempts = new AtomicInteger();
        handler.behaviour = run -> {
            written.add(run.attemptKey()); // an attempt-attributed output, not yet visible
            if (attempts.incrementAndGet() == 1) {
                return JobOutcome.failed("STORAGE_UNAVAILABLE", "Transient.", true);
            }
            return JobOutcome.succeeded(() -> registered.add(run.attemptKey()), () -> true);
        };
        engine.runAvailable();
        clock.advance(Duration.ofSeconds(30));
        engine.runAvailable();

        assertThat(job(id).state()).isEqualTo(JobState.SUCCEEDED);
        assertThat(written).hasSize(2); // two attempts wrote under two different keys
        assertThat(registered).hasSize(1); // only the finalize made one of them visible
    }

    @Test
    void anAttemptThatPassesItsDeadlineStopsAtASafePointAndIsRetried() {
        engine = engine(run, JobSettings.defaults().withTimeout(JobKind.INGESTION, Duration.ofSeconds(5)));
        jobs = service(engine);
        JobId id = create();
        handler.behaviour = run -> {
            for (int chunk = 0; chunk < 100; chunk++) {
                clock.advance(Duration.ofSeconds(1));
                if (run.stopRequested().isPresent()) {
                    assertThat(run.stopRequested()).contains(StopReason.TIMED_OUT);
                    return JobOutcome.stopped();
                }
            }
            return JobOutcome.succeeded(() -> { }, () -> true);
        };
        engine.runAvailable();

        JobView timedOut = job(id);
        assertThat(timedOut.state()).isEqualTo(JobState.RETRY_PENDING);
        assertThat(timedOut.failureCode()).isEqualTo(JobEngine.TIMED_OUT);
        assertThat(jobs.attempts(context, id)).singleElement()
                .satisfies(a -> assertThat(a.state()).isEqualTo(AttemptState.TIMED_OUT));
    }

    // --- Cancellation --------------------------------------------------------------------------

    @Test
    void queuedAndRetryPendingJobsAreCancelledAtOnceAndFinishedJobsRefuse() {
        JobId queued = create();
        assertThat(jobs.cancel(context, queued).state()).isEqualTo(JobState.CANCELLED);
        assertThatThrownBy(() -> jobs.cancel(context, queued)).isInstanceOf(JobException.class)
                .satisfies(e -> assertThat(((JobException) e).errorCode()).isEqualTo(JobErrors.JOB_ALREADY_FINISHED));

        JobId retrying = create();
        handler.behaviour = run -> JobOutcome.failed("TRANSIENT", "Transient.", true);
        engine.runAvailable();
        assertThat(job(retrying).state()).isEqualTo(JobState.RETRY_PENDING);
        assertThat(jobs.cancel(context, retrying).state()).isEqualTo(JobState.CANCELLED);
        assertThat(history(retrying)).endsWith("JOB_CANCELLED");
    }

    @Test
    void aCancelDuringStreamingStopsTheAttemptAtItsNextSafePoint() throws Exception {
        JobId id = create();
        CountDownLatch streaming = new CountDownLatch(1);
        AtomicInteger outputsLeft = new AtomicInteger();
        handler.behaviour = run -> {
            outputsLeft.incrementAndGet(); // a partial output exists
            streaming.countDown();
            for (int chunk = 0; chunk < 10_000; chunk++) {
                if (run.stopRequested().isPresent()) {
                    outputsLeft.decrementAndGet(); // the handler removes its own partial output
                    return JobOutcome.stopped();
                }
                sleep(5);
            }
            return JobOutcome.succeeded(() -> { }, () -> true);
        };
        Claimed claimed = engine.claimNext().orElseThrow();
        Thread worker = new Thread(() -> engine.execute(claimed));
        worker.start();
        assertThat(streaming.await(10, TimeUnit.SECONDS)).isTrue();

        JobView requested = jobs.cancel(context, id);
        assertThat(requested.state()).isEqualTo(JobState.RUNNING);
        assertThat(requested.cancelRequested()).isTrue();
        worker.join(10_000);

        assertThat(job(id).state()).isEqualTo(JobState.CANCELLED);
        assertThat(outputsLeft).hasValue(0);
        assertThat(jobs.attempts(context, id)).singleElement()
                .satisfies(a -> assertThat(a.state()).isEqualTo(AttemptState.CANCELLED));
        assertThat(history(id)).containsSubsequence("JOB_STARTED", "JOB_CANCEL_REQUESTED", "JOB_CANCELLED");
    }

    @Test
    void aCancelThatCommitsBeforeTheFinalizeWinsAndTheOutputsAreDiscarded() {
        JobId id = create();
        AtomicInteger finalized = new AtomicInteger();
        AtomicInteger discarded = new AtomicInteger();
        handler.behaviour = run -> {
            jobs.cancel(context, run.job().jobId()); // the cancel commits first
            return JobOutcome.succeeded(finalized::incrementAndGet, () -> {
                discarded.incrementAndGet();
                return true;
            });
        };
        engine.runAvailable();

        assertThat(job(id).state()).isEqualTo(JobState.CANCELLED);
        assertThat(finalized).hasValue(0);
        assertThat(discarded).hasValue(1);
    }

    @Test
    void aCancelThatCannotProveTheOutputsGoneNeedsReview() {
        JobId id = create();
        handler.behaviour = run -> {
            jobs.cancel(context, run.job().jobId());
            return JobOutcome.succeeded(() -> { }, () -> false);
        };
        engine.runAvailable();
        assertThat(job(id).state()).isEqualTo(JobState.RECOVERY_REQUIRED);
        assertThat(job(id).failureCode()).isEqualTo("JOB_CANCEL_UNPROVEN");
    }

    @Test
    void aFinalizeThatCommitsBeforeTheCancelWins() {
        JobId id = create();
        handler.behaviour = run -> JobOutcome.succeeded(() -> { }, () -> true);
        engine.runAvailable();
        assertThat(job(id).state()).isEqualTo(JobState.SUCCEEDED);
        assertThatThrownBy(() -> jobs.cancel(context, id)).isInstanceOf(JobException.class)
                .satisfies(e -> assertThat(((JobException) e).errorCode()).isEqualTo(JobErrors.JOB_ALREADY_FINISHED));
    }

    @Test
    void aHandlerThatThrowsLeavesTheJobWaitingForReview() {
        JobId id = create();
        handler.behaviour = run -> {
            throw new IllegalStateException("boom");
        };
        engine.runAvailable();
        assertThat(job(id).state()).isEqualTo(JobState.RECOVERY_REQUIRED);
        assertThat(job(id).failureCode()).isEqualTo(JobEngine.HANDLER_ERROR);
    }

    @Test
    void aFinalizerThatFailsRollsBackAndTheDiscardedAttemptIsRetried() {
        JobId id = create();
        handler.behaviour = run -> JobOutcome.succeeded(() -> {
            throw new IllegalStateException("constraint");
        }, () -> true);
        engine.runAvailable();
        JobView job = job(id);
        assertThat(job.state()).isEqualTo(JobState.RETRY_PENDING);
        assertThat(job.failureCode()).isEqualTo("JOB_FINALIZE_FAILED");
    }

    // --- Restart and reconciliation ------------------------------------------------------------

    @Test
    void afterARestartEachInterruptedAttemptIsReconciledFromItsEvidence() {
        JobId complete = create();
        JobId clean = create();
        JobId uncertain = create();
        // The previous run claimed all three and died mid-step.
        JobEngine previous = engine(ApplicationRunId.random(), JobSettings.defaults());
        for (int i = 0; i < 3; i++) {
            Claimed claimed = previous.claimNext().orElseThrow();
            assertThat(repository.step(claimed.job().jobId(), claimed.attempt(),
                    ownerOf(claimed.job().jobId()), "STORING", clock.instant())).isTrue();
        }
        AtomicInteger finalized = new AtomicInteger();
        handler.verdict = job -> {
            if (job.jobId().equals(complete)) {
                return Reconciliation.complete(finalized::incrementAndGet);
            }
            return job.jobId().equals(clean) ? Reconciliation.clean()
                    : Reconciliation.uncertain("EVIDENCE_UNCLEAR", "The stored copy could not be verified.");
        };

        assertThat(engine.reconcileOrphans()).isEqualTo(3);

        assertThat(job(complete).state()).isEqualTo(JobState.SUCCEEDED);
        assertThat(finalized).hasValue(1);
        assertThat(job(clean).state()).isEqualTo(JobState.RETRY_PENDING);
        assertThat(job(uncertain).state()).isEqualTo(JobState.RECOVERY_REQUIRED);
        assertThat(job(uncertain).failureCode()).isEqualTo("EVIDENCE_UNCLEAR");
        for (JobId id : List.of(complete, clean, uncertain)) {
            assertThat(jobs.attempts(context, id)).singleElement()
                    .satisfies(a -> assertThat(a.state()).isEqualTo(AttemptState.INTERRUPTED));
            assertThat(history(id)).contains("JOB_RECONCILED");
        }
        assertThat(engine.reconcileOrphans()).isZero(); // nothing is reconciled twice
    }

    @Test
    void attemptsOfTheCurrentRunAreNeverReconciledAndAStaleHandlerCannotChangeAnything() {
        JobId id = create();
        ApplicationRunId gone = ApplicationRunId.random();
        JobEngine previous = engine(gone, JobSettings.defaults());
        Claimed stale = previous.claimNext().orElseThrow();
        JobId mine = create();
        Claimed current = engine.claimNext().orElseThrow();
        handler.verdict = job -> Reconciliation.clean();

        assertThat(engine.reconcileOrphans()).isEqualTo(1);
        assertThat(job(mine).state()).isEqualTo(JobState.RUNNING); // its own attempt is not touched
        // The handler of the gone run wakes up late: its fenced update changes nothing.
        assertThat(repository.finishRunning(id, stale.attempt(), gone, true,
                new Ending(JobState.SUCCEEDED, AttemptState.SUCCEEDED, null, null, null, null), clock.instant()))
                .isFalse();
        assertThat(repository.step(id, stale.attempt(), gone, "LATE", clock.instant())).isFalse();
        assertThat(job(id).state()).isEqualTo(JobState.RETRY_PENDING);
        assertThat(current.job().jobId()).isEqualTo(mine);
    }

    @Test
    void aCrashBetweenInterruptAndVerdictIsReconciledAtTheNextStart() {
        JobId id = create();
        ApplicationRunId gone = ApplicationRunId.random();
        Claimed claimed = engine(gone, JobSettings.defaults()).claimNext().orElseThrow();
        // The last start marked the attempt INTERRUPTED and stopped before recording a verdict.
        assertThat(repository.interrupt(id, claimed.attempt(), gone.value(), clock.instant())).isTrue();
        handler.verdict = job -> Reconciliation.uncertain("EVIDENCE_UNCLEAR", "Unclear.");

        assertThat(engine.reconcileOrphans()).isEqualTo(1);
        assertThat(job(id).state()).isEqualTo(JobState.RECOVERY_REQUIRED);
    }

    // --- Review actions ------------------------------------------------------------------------

    @Test
    void reviewRetryQueuesOneMoreAttemptOnlyWhenTheEvidenceIsNowClean() {
        JobId id = create();
        handler.behaviour = run -> JobOutcome.uncertain("EVIDENCE_UNCLEAR", "Unclear.");
        engine.runAvailable();
        assertThat(job(id).state()).isEqualTo(JobState.RECOVERY_REQUIRED);

        handler.verdict = job -> Reconciliation.uncertain("EVIDENCE_UNCLEAR", "Still unclear.");
        assertThatThrownBy(() -> jobs.reviewRetry(context, id)).isInstanceOf(JobException.class)
                .satisfies(e -> assertThat(((JobException) e).errorCode()).isEqualTo(JobErrors.JOB_NOT_REVIEWABLE));
        assertThat(job(id).state()).isEqualTo(JobState.RECOVERY_REQUIRED);

        handler.verdict = job -> Reconciliation.clean();
        JobView retried = jobs.reviewRetry(context, id);
        assertThat(retried.state()).isEqualTo(JobState.QUEUED);
        assertThat(retried.maxAttempts()).isEqualTo(4);
        handler.behaviour = run -> JobOutcome.succeeded(() -> { }, () -> true);
        engine.runAvailable();
        assertThat(job(id).state()).isEqualTo(JobState.SUCCEEDED);
        assertThat(history(id)).containsSubsequence("JOB_RECOVERY_REQUIRED", "JOB_REVIEW_RETRIED", "JOB_STARTED",
                "JOB_SUCCEEDED");
    }

    @Test
    void reviewCloseFailsTheJobAndOnlyRecoveryRequiredJobsAreReviewable() {
        JobId id = create();
        assertThatThrownBy(() -> jobs.reviewClose(context, id)).isInstanceOf(JobException.class)
                .satisfies(e -> assertThat(((JobException) e).errorCode()).isEqualTo(JobErrors.JOB_NOT_REVIEWABLE));
        handler.behaviour = run -> JobOutcome.uncertain("EVIDENCE_UNCLEAR", "Unclear.");
        engine.runAvailable();
        assertThatThrownBy(() -> jobs.cancel(context, id)).isInstanceOf(JobException.class);

        JobView closed = jobs.reviewClose(context, id);
        assertThat(closed.state()).isEqualTo(JobState.FAILED);
        assertThat(closed.failureCode()).isEqualTo("EVIDENCE_UNCLEAR");
        assertThat(history(id)).endsWith("JOB_REVIEW_CLOSED");
    }

    // --- Helpers -------------------------------------------------------------------------------

    private ApplicationRunId ownerOf(JobId id) {
        return new ApplicationRunId(jdbc.sql("SELECT owner_run_id FROM execution_job_attempts WHERE job_id = :id"
                + " AND state = 'RUNNING'").param("id", id.value()).query(UUID.class).single());
    }

    private List<String> outboxTypes() {
        return jdbc.sql("SELECT event_type FROM platform_outbox ORDER BY event_sequence").query(String.class).list();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static final AccessControl ALLOW_ALL = new AccessControl() {
        @Override
        public void require(WorkspaceContext context, Permission permission) {
        }

        @Override
        public boolean allows(WorkspaceContext context, Permission permission) {
            return true;
        }
    };

    private static final class TestHandler implements JobHandler {
        volatile Function<JobRun, JobOutcome> behaviour = run -> JobOutcome.succeeded(() -> { }, () -> true);
        volatile Function<JobView, Reconciliation> verdict = job -> Reconciliation.clean();

        @Override
        public JobKind kind() {
            return JobKind.INGESTION;
        }

        @Override
        public JobOutcome run(JobRun run) {
            return behaviour.apply(run);
        }

        @Override
        public Reconciliation reconcile(JobView job, int attempt, UUID attemptKey) {
            return verdict.apply(job);
        }
    }

    /** A clock the test moves forward by hand, safe to read from several threads. */
    static final class MutableClock extends Clock {
        private volatile Instant now;

        MutableClock(Instant start) {
            this.now = start;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
