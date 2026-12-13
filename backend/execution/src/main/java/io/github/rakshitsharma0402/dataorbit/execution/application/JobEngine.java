package io.github.rakshitsharma0402.dataorbit.execution.application;

import io.github.rakshitsharma0402.dataorbit.execution.api.AttemptKeys;
import io.github.rakshitsharma0402.dataorbit.execution.api.AttemptState;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobHandler;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobKind;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobOutcome;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobProgressListener;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobRun;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobSettings;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobState;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobView;
import io.github.rakshitsharma0402.dataorbit.execution.api.Reconciliation;
import io.github.rakshitsharma0402.dataorbit.execution.api.StopReason;
import io.github.rakshitsharma0402.dataorbit.execution.application.JobRepository.Claimed;
import io.github.rakshitsharma0402.dataorbit.execution.application.JobRepository.Ending;
import io.github.rakshitsharma0402.dataorbit.execution.application.JobRepository.Orphan;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.CorrelationId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Principal;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionOperations;

/**
 * The embedded executor's logic (specification 04): claims queued jobs (T2), runs their handlers
 * outside any transaction, and records each outcome in one short transaction fenced on job, attempt
 * and owner run (T4 to T9). It requeues due retries (T10), stops attempts at their deadline or on
 * cancel through a cooperative token, and reconciles at startup the attempts of runs that are gone.
 *
 * <p>Threads are not managed here: {@code EmbeddedJobExecutor} calls these methods from its
 * dispatcher and worker threads, and tests call them directly.
 */
public final class JobEngine {

    private static final Logger LOG = LoggerFactory.getLogger(JobEngine.class);

    /** Failure code of an attempt that passed its deadline. */
    public static final String TIMED_OUT = "JOB_TIMED_OUT";
    /** Failure code of an attempt whose handler threw. */
    public static final String HANDLER_ERROR = "JOB_HANDLER_ERROR";
    /** Failure code when no handler is registered for a kind. */
    public static final String NO_HANDLER = "JOB_NO_HANDLER";

    private static final Duration FIRST_RETRY = Duration.ofSeconds(30);
    private static final Duration LONGEST_RETRY = Duration.ofMinutes(15);
    private static final int DUE_BATCH = 100;

    private final JobRepository repository;
    private final JobHistory history;
    private final Supplier<List<JobHandler>> handlerSource;
    private volatile Map<JobKind, JobHandler> handlers;
    private final ApplicationRunId run;
    private final TransactionOperations transactions;
    private final Clock clock;
    private final JobSettings settings;
    private final Supplier<JobProgressListener> progress;
    private final Map<JobId, Token> running = new ConcurrentHashMap<>();

    public JobEngine(JobRepository repository, DomainEventPublisher events, Supplier<List<JobHandler>> handlers,
            ApplicationRunId run, TransactionOperations transactions, Clock clock, JobSettings settings,
            Supplier<JobProgressListener> progress) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.history = new JobHistory(repository, events);
        this.handlerSource = Objects.requireNonNull(handlers, "handlers");
        this.run = Objects.requireNonNull(run, "run");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.progress = Objects.requireNonNull(progress, "progress");
    }

    JobSettings settings() {
        return settings;
    }

    JobHistory history() {
        return history;
    }

    Optional<JobHandler> handler(JobKind kind) {
        Map<JobKind, JobHandler> current = handlers;
        if (current == null) {
            Map<JobKind, JobHandler> byKind = new EnumMap<>(JobKind.class);
            for (JobHandler handler : handlerSource.get()) {
                if (byKind.put(handler.kind(), handler) != null) {
                    throw new IllegalStateException("two handlers for job kind " + handler.kind());
                }
            }
            current = Map.copyOf(byKind);
            handlers = current;
        }
        return Optional.ofNullable(current.get(kind));
    }

    // --- Startup reconciliation (specification 04, section 7) -----------------------------------

    /**
     * Reconciles every running job whose attempt belongs to a run that is gone. The runtime ownership
     * lock proves that run is gone; no elapsed time is ever used. Call before claiming anything.
     *
     * @return how many jobs were reconciled
     */
    public int reconcileOrphans() {
        int reconciled = 0;
        for (Orphan orphan : repository.orphans(run)) {
            try {
                if (reconcile(orphan)) {
                    reconciled++;
                }
            } catch (RuntimeException e) {
                LOG.error("Job {} could not be reconciled; it stays as it is until the next start", orphan.jobId(), e);
            }
        }
        return reconciled;
    }

    private boolean reconcile(Orphan orphan) {
        Instant now = clock.instant();
        if (orphan.attemptState() == AttemptState.RUNNING) {
            Boolean marked = transactions.execute(status -> repository.interrupt(orphan.jobId(), orphan.attempt(),
                    orphan.ownerRunId(), now));
            if (!Boolean.TRUE.equals(marked)) {
                return false;
            }
        }
        JobView job = repository.find(orphan.jobId()).orElseThrow();
        UUID key = AttemptKeys.of(job.jobId(), orphan.attempt());
        Reconciliation verdict = handler(job.kind())
                .map(handler -> safeReconcile(handler, job, orphan.attempt(), key))
                .orElseGet(() -> Reconciliation.uncertain(NO_HANDLER, "No handler is registered for this kind of job."));
        Instant end = clock.instant();
        Boolean done = transactions.execute(status -> switch (verdict) {
            case Reconciliation.Complete(Runnable finalizer) -> {
                if (!repository.finishInterrupted(job.jobId(), orphan.attempt(),
                        new Ending(JobState.SUCCEEDED, AttemptState.INTERRUPTED, null, null, null, null), end)) {
                    yield false;
                }
                finalizer.run();
                record(job, "JOB_RECONCILED", details(orphan.attempt(), "verdict", "COMPLETE"), end);
                record(job, "JOB_SUCCEEDED", details(orphan.attempt(), "reconciled", true), end);
                yield true;
            }
            case Reconciliation.Clean clean -> {
                Ending ending = failureEnding(job, orphan.attempt(), AttemptState.INTERRUPTED, "JOB_INTERRUPTED",
                        "The application stopped while this job ran; no output was registered.", true, end);
                if (!repository.finishInterrupted(job.jobId(), orphan.attempt(), ending, end)) {
                    yield false;
                }
                record(job, "JOB_RECONCILED", details(orphan.attempt(), "verdict", "CLEAN"), end);
                recordFailure(job, orphan.attempt(), ending, end);
                yield true;
            }
            case Reconciliation.Uncertain(String code, String diagnostic) -> {
                Ending ending = new Ending(JobState.RECOVERY_REQUIRED, AttemptState.INTERRUPTED, code, diagnostic,
                        false, null);
                if (!repository.finishInterrupted(job.jobId(), orphan.attempt(), ending, end)) {
                    yield false;
                }
                record(job, "JOB_RECONCILED", details(orphan.attempt(), "verdict", "UNCERTAIN"), end);
                record(job, "JOB_RECOVERY_REQUIRED", failureDetails(orphan.attempt(), code), end);
                yield true;
            }
        });
        return Boolean.TRUE.equals(done);
    }

    private static Reconciliation safeReconcile(JobHandler handler, JobView job, int attempt, UUID key) {
        try {
            return handler.reconcile(job, attempt, key);
        } catch (RuntimeException e) {
            LOG.warn("Reconciling job {} failed; the job waits for review", job.jobId(), e);
            return Reconciliation.uncertain(HANDLER_ERROR, "The evidence of this job could not be examined.");
        }
    }

    // --- Dispatch ------------------------------------------------------------------------------

    /** T10 for every due retry. */
    public int requeueDue() {
        int requeued = 0;
        Instant now = clock.instant();
        for (JobId jobId : repository.dueRetries(now, DUE_BATCH)) {
            Boolean changed = transactions.execute(status -> {
                if (!repository.requeue(jobId, now)) {
                    return false;
                }
                JobView job = repository.find(jobId).orElseThrow();
                record(job, "JOB_REQUEUED", Map.of("nextAttempt", job.attemptCount() + 1), now);
                return true;
            });
            if (Boolean.TRUE.equals(changed)) {
                requeued++;
            }
        }
        return requeued;
    }

    /** T2: claims the oldest queued job, if any. */
    public Optional<Claimed> claimNext() {
        Instant now = clock.instant();
        return transactions.execute(status -> {
            Optional<Claimed> claimed = repository.claimNext(run, now);
            claimed.ifPresent(c -> record(c.job(), "JOB_STARTED",
                    details(c.attempt(), "deadlineAt", c.deadlineAt().toString()), now));
            return claimed;
        });
    }

    /** Runs a claimed attempt to its end and records the outcome. Never throws. */
    public void execute(Claimed claimed) {
        JobView job = claimed.job();
        Token token = new Token(claimed.deadlineAt());
        running.put(job.jobId(), token);
        JobOutcome outcome;
        try {
            Optional<JobHandler> handler = handler(job.kind());
            if (handler.isEmpty()) {
                outcome = JobOutcome.uncertain(NO_HANDLER, "No handler is registered for this kind of job.");
            } else {
                try {
                    outcome = handler.get().run(new Run(job, claimed.attempt(), token));
                } catch (RuntimeException e) {
                    LOG.warn("The handler of job {} failed; the job waits for review", job.jobId(), e);
                    outcome = JobOutcome.uncertain(HANDLER_ERROR, "The job stopped unexpectedly; its outcome is unknown.");
                }
            }
            apply(job, claimed.attempt(), token, outcome);
        } catch (RuntimeException e) {
            LOG.error("The outcome of job {} could not be recorded; startup reconciliation will examine it",
                    job.jobId(), e);
        } finally {
            running.remove(job.jobId());
        }
    }

    /** Runs due retries and queued jobs in the calling thread until none is left. For tests and tools. */
    public int runAvailable() {
        int ran = 0;
        requeueDue();
        Optional<Claimed> next;
        while ((next = claimNext()).isPresent()) {
            execute(next.get());
            ran++;
            requeueDue();
        }
        return ran;
    }

    /** Asks the attempts whose deadline passed to stop. */
    public void expireDeadlines() {
        Instant now = clock.instant();
        running.values().forEach(token -> {
            if (!token.deadlineAt.isAfter(now)) {
                token.stop(StopReason.TIMED_OUT);
            }
        });
    }

    /** Asks a locally running attempt to stop at its next safe point. */
    public void signalStop(JobId jobId, StopReason reason) {
        Token token = running.get(jobId);
        if (token != null) {
            token.stop(reason);
        }
    }

    /** Asks every running attempt to stop, for shutdown. */
    public void stopAll() {
        running.values().forEach(token -> token.stop(StopReason.SHUTDOWN));
    }

    /** How many attempts this run is executing now. */
    public int runningCount() {
        return running.size();
    }

    // --- Outcomes ------------------------------------------------------------------------------

    private void apply(JobView job, int attempt, Token token, JobOutcome outcome) {
        Instant now = clock.instant();
        switch (outcome) {
            case JobOutcome.Succeeded succeeded -> applySuccess(job, attempt, succeeded, now);
            case JobOutcome.Failed(String code, String diagnostic, boolean retryable) -> {
                AttemptState attemptState = token.reason() == StopReason.TIMED_OUT ? AttemptState.TIMED_OUT
                        : AttemptState.FAILED;
                finishFailure(job, attempt, attemptState, code, diagnostic, retryable, now);
            }
            case JobOutcome.Stopped stopped -> {
                StopReason reason = token.reason();
                if (reason == StopReason.CANCELLED) {
                    finish(job, attempt, false, new Ending(JobState.CANCELLED, AttemptState.CANCELLED, null, null, null,
                            null), "JOB_CANCELLED", details(attempt, "atSafePoint", true), now);
                } else if (reason == StopReason.TIMED_OUT) {
                    finishFailure(job, attempt, AttemptState.TIMED_OUT, TIMED_OUT,
                            "The attempt passed its deadline and stopped at a safe point.", true, now);
                } else {
                    finishFailure(job, attempt, AttemptState.FAILED, "JOB_INTERRUPTED",
                            "The attempt stopped at a safe point before it finished.", true, now);
                }
            }
            case JobOutcome.Uncertain(String code, String diagnostic) -> finish(job, attempt, false,
                    new Ending(JobState.RECOVERY_REQUIRED, AttemptState.FAILED, code, diagnostic, false, null),
                    "JOB_RECOVERY_REQUIRED", failureDetails(attempt, code), now);
        }
    }

    private void applySuccess(JobView job, int attempt, JobOutcome.Succeeded succeeded, Instant now) {
        boolean committed;
        try {
            committed = Boolean.TRUE.equals(transactions.execute(status -> {
                if (!repository.finishRunning(job.jobId(), attempt, run, true,
                        new Ending(JobState.SUCCEEDED, AttemptState.SUCCEEDED, null, null, null, null), now)) {
                    return false;
                }
                succeeded.finalizer().run();
                record(job, "JOB_SUCCEEDED", details(attempt, "step", job.step()), now);
                return true;
            }));
        } catch (RuntimeException e) {
            LOG.warn("The finalize transaction of job {} failed and was rolled back", job.jobId(), e);
            if (discard(job, succeeded)) {
                finishFailure(job, attempt, AttemptState.FAILED, "JOB_FINALIZE_FAILED",
                        "The results could not be committed; nothing was registered.", true, clock.instant());
            } else {
                finish(job, attempt, false, new Ending(JobState.RECOVERY_REQUIRED, AttemptState.FAILED,
                        "JOB_FINALIZE_FAILED", "The results could not be committed and their removal is unproven.",
                        false, null), "JOB_RECOVERY_REQUIRED", failureDetails(attempt, "JOB_FINALIZE_FAILED"),
                        clock.instant());
            }
            return;
        }
        if (committed) {
            return;
        }
        // The fence refused. Either a cancel committed first, or this attempt no longer owns the job.
        Optional<JobView> current = repository.find(job.jobId());
        boolean ours = current.isPresent() && current.get().state() == JobState.RUNNING
                && current.get().attemptCount() == attempt
                && repository.attempt(job.jobId(), attempt)
                        .filter(a -> a.state() == AttemptState.RUNNING && a.ownerRunId().equals(run.value()))
                        .isPresent();
        if (!ours) {
            LOG.warn("Job {} changed while attempt {} ran; its result was not recorded", job.jobId(), attempt);
            return;
        }
        Instant later = clock.instant();
        if (discard(job, succeeded)) {
            finish(job, attempt, false, new Ending(JobState.CANCELLED, AttemptState.CANCELLED, null, null, null, null),
                    "JOB_CANCELLED", details(attempt, "beforeFinalize", true), later);
        } else {
            finish(job, attempt, false, new Ending(JobState.RECOVERY_REQUIRED, AttemptState.FAILED, "JOB_CANCEL_UNPROVEN",
                    "The job was cancelled before its results were committed, and their removal is unproven.", false,
                    null), "JOB_RECOVERY_REQUIRED", failureDetails(attempt, "JOB_CANCEL_UNPROVEN"), later);
        }
    }

    private static boolean discard(JobView job, JobOutcome.Succeeded succeeded) {
        try {
            return succeeded.discardOutputs().getAsBoolean();
        } catch (RuntimeException e) {
            LOG.warn("The outputs of job {} could not be removed", job.jobId(), e);
            return false;
        }
    }

    private void finishFailure(JobView job, int attempt, AttemptState attemptState, String code, String diagnostic,
            boolean retryable, Instant now) {
        JobView current = repository.find(job.jobId()).orElse(job);
        Ending ending = failureEnding(current, attempt, attemptState, code, diagnostic, retryable, now);
        String type = ending.jobState() == JobState.RETRY_PENDING ? "JOB_RETRY_SCHEDULED" : "JOB_FAILED";
        Map<String, Object> details = failureDetails(attempt, code);
        if (ending.nextAttemptAt() != null) {
            details.put("nextAttemptAt", ending.nextAttemptAt().toString());
        }
        finish(job, attempt, false, ending, type, details, now);
    }

    private Ending failureEnding(JobView job, int attempt, AttemptState attemptState, String code, String diagnostic,
            boolean retryable, Instant now) {
        if (retryable && attempt < job.maxAttempts()) {
            return new Ending(JobState.RETRY_PENDING, attemptState, code, diagnostic, true,
                    now.plus(backoff(attempt + 1)));
        }
        return new Ending(JobState.FAILED, attemptState, code, diagnostic, retryable, null);
    }

    private void recordFailure(JobView job, int attempt, Ending ending, Instant now) {
        Map<String, Object> details = failureDetails(attempt, ending.failureCode());
        if (ending.nextAttemptAt() != null) {
            details.put("nextAttemptAt", ending.nextAttemptAt().toString());
        }
        record(job, ending.jobState() == JobState.RETRY_PENDING ? "JOB_RETRY_SCHEDULED" : "JOB_FAILED", details, now);
    }

    private void finish(JobView job, int attempt, boolean requireNoCancel, Ending ending, String eventType,
            Map<String, Object> details, Instant now) {
        Boolean changed = transactions.execute(status -> {
            if (!repository.finishRunning(job.jobId(), attempt, run, requireNoCancel, ending, now)) {
                return false;
            }
            record(job, eventType, details, now);
            return true;
        });
        if (!Boolean.TRUE.equals(changed)) {
            LOG.warn("Job {} changed while attempt {} ran; its outcome {} was not recorded", job.jobId(), attempt,
                    ending.jobState());
        } else if (ending.jobState() == JobState.RECOVERY_REQUIRED) {
            LOG.warn("Job {} ({}) needs review: {}", job.jobId(), job.kind(), ending.failureCode());
        }
    }

    /** Backoff before attempt {@code n} (n ≥ 2): 30 s × 2^(n−2), at most 15 minutes, no jitter. */
    public static Duration backoff(int attempt) {
        int doublings = Math.max(0, Math.min(attempt - 2, 10));
        Duration delay = FIRST_RETRY.multipliedBy(1L << doublings);
        return delay.compareTo(LONGEST_RETRY) > 0 ? LONGEST_RETRY : delay;
    }

    // --- History -------------------------------------------------------------------------------

    void record(JobView job, String type, Map<String, Object> details, Instant now) {
        history.record(job.workspaceId(), job.jobId(), job.kind(), type, details, Principal.SYSTEM,
                new CorrelationId(job.jobId().value()), now);
    }

    private static Map<String, Object> details(int attempt, String key, Object value) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("attempt", attempt);
        details.put(key, value);
        return details;
    }

    private static Map<String, Object> failureDetails(int attempt, String code) {
        return details(attempt, "failureCode", code);
    }

    // --- Running attempts ----------------------------------------------------------------------

    /** The cooperative stop signal of one running attempt. The first reason wins. */
    static final class Token {
        private final Instant deadlineAt;
        private volatile StopReason reason;

        Token(Instant deadlineAt) {
            this.deadlineAt = deadlineAt;
        }

        synchronized void stop(StopReason why) {
            if (reason == null) {
                reason = why;
            }
        }

        StopReason reason() {
            return reason;
        }
    }

    private final class Run implements JobRun {
        private final JobView job;
        private final int attempt;
        private final Token token;
        private final UUID key;
        private final WorkspaceContext context;
        private volatile String step;

        Run(JobView job, int attempt, Token token) {
            this.job = job;
            this.attempt = attempt;
            this.token = token;
            this.key = AttemptKeys.of(job.jobId(), attempt);
            this.context = WorkspaceContext.system(job.workspaceId(), new CorrelationId(job.jobId().value()));
        }

        @Override
        public JobView job() {
            return job;
        }

        @Override
        public int attempt() {
            return attempt;
        }

        @Override
        public UUID attemptKey() {
            return key;
        }

        @Override
        public WorkspaceContext context() {
            return context;
        }

        @Override
        public Optional<StopReason> stopRequested() {
            if (token.reason() == null && !token.deadlineAt.isAfter(clock.instant())) {
                token.stop(StopReason.TIMED_OUT);
            }
            return Optional.ofNullable(token.reason());
        }

        @Override
        public boolean step(String newStep) {
            Instant now = clock.instant();
            Boolean changed = transactions.execute(status -> {
                if (!repository.step(job.jobId(), attempt, run, newStep, now)) {
                    return false;
                }
                record(job, "JOB_STEP_CHANGED", details(attempt, "step", newStep), now);
                return true;
            });
            if (Boolean.TRUE.equals(changed)) {
                step = newStep;
                notifyProgress(newStep, null);
                return true;
            }
            return false;
        }

        @Override
        public void progress(int percent) {
            if (percent < 0 || percent > 100) {
                throw new IllegalArgumentException("percent must be between 0 and 100");
            }
            notifyProgress(step, percent);
        }

        private void notifyProgress(String currentStep, Integer percent) {
            try {
                progress.get().progressed(job.workspaceId(), job.jobId(), currentStep, percent);
            } catch (RuntimeException e) {
                LOG.debug("A progress listener failed; progress is best effort", e);
            }
        }
    }
}
