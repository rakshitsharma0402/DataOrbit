package io.github.rakshitsharma0402.dataorbit.execution.application;

import io.github.rakshitsharma0402.dataorbit.execution.api.AttemptKeys;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobAttemptView;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobCommands;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobErrors;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobEventView;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobException;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobKind;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobQueries;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobState;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobView;
import io.github.rakshitsharma0402.dataorbit.execution.api.NewJob;
import io.github.rakshitsharma0402.dataorbit.execution.api.Reconciliation;
import io.github.rakshitsharma0402.dataorbit.execution.api.StopReason;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessControl;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Page;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Permission;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Principal;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Job commands and queries (specification 04). Creation joins the caller's transaction; cancel and
 * review are short transactions of their own, each fenced on the state they leave.
 */
public final class JobService implements JobCommands, JobQueries {

    /** Most history entries returned at once. */
    public static final int MAX_EVENTS = 500;

    private final JobRepository repository;
    private final JobEngine engine;
    private final AccessControl access;
    private final TransactionOperations transactions;
    private final Clock clock;
    private final Consumer<JobId> afterCreate;

    /**
     * @param afterCreate runs after a transaction that created a job commits, to wake the executor
     */
    public JobService(JobRepository repository, JobEngine engine, AccessControl access,
            TransactionOperations transactions, Clock clock, Consumer<JobId> afterCreate) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.engine = Objects.requireNonNull(engine, "engine");
        this.access = Objects.requireNonNull(access, "access");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.afterCreate = Objects.requireNonNull(afterCreate, "afterCreate");
    }

    @Override
    public JobId create(WorkspaceContext context, NewJob job) {
        Objects.requireNonNull(job, "job");
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("A job is created in the transaction of the request that needs it");
        }
        if (!context.workspaceId().equals(job.workspaceId())) {
            throw new IllegalArgumentException("the job belongs to another workspace");
        }
        JobId jobId = JobId.random();
        Instant now = clock.instant();
        int maxAttempts = engine.settings().maxAttempts().get(job.kind());
        int timeout = (int) engine.settings().timeouts().get(job.kind()).toSeconds();
        if (!repository.insert(jobId, job, maxAttempts, timeout, accountOf(context.principal()), now)) {
            throw new JobException(JobErrors.JOB_CONFLICT, "This subject already has an active job.", null);
        }
        engine.history().record(job.workspaceId(), jobId, job.kind(), "JOB_CREATED",
                Map.of("subjectId", job.subjectId().toString(), "maxAttempts", maxAttempts), context.principal(),
                context.correlationId(), now);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                afterCreate.accept(jobId);
            }
        });
        return jobId;
    }

    @Override
    public JobView cancel(WorkspaceContext context, JobId jobId) {
        access.require(context, Permission.JOB_CANCEL);
        JobView job = find(context, jobId);
        Instant now = clock.instant();
        Boolean changed = transactions.execute(status -> switch (job.state()) {
            case QUEUED, RETRY_PENDING -> {
                if (!repository.cancelWaiting(context.workspaceId(), jobId, job.state(), now)) {
                    yield false;
                }
                record(context, job, "JOB_CANCELLED", Map.of("from", job.state().name()), now);
                yield true;
            }
            case RUNNING -> {
                if (!repository.requestCancel(context.workspaceId(), jobId, now)) {
                    yield false;
                }
                record(context, job, "JOB_CANCEL_REQUESTED", Map.of("attempt", job.attemptCount()), now);
                yield true;
            }
            case RECOVERY_REQUIRED -> throw new JobException(JobErrors.JOB_NOT_REVIEWABLE,
                    "This job waits for review; close it as failed instead.", jobId);
            case SUCCEEDED, FAILED, CANCELLED -> throw new JobException(JobErrors.JOB_ALREADY_FINISHED,
                    "The job has already finished.", jobId);
        });
        if (!Boolean.TRUE.equals(changed)) {
            JobView current = find(context, jobId);
            if (current.state().terminal()) {
                throw new JobException(JobErrors.JOB_ALREADY_FINISHED, "The job has already finished.", jobId);
            }
            throw new JobException(JobErrors.JOB_CONFLICT, "The job changed while it was being cancelled.", jobId);
        }
        if (job.state() == JobState.RUNNING) {
            engine.signalStop(jobId, StopReason.CANCELLED);
        }
        return find(context, jobId);
    }

    @Override
    public JobView reviewRetry(WorkspaceContext context, JobId jobId) {
        access.require(context, Permission.JOB_REVIEW);
        JobView job = reviewable(context, jobId);
        Reconciliation verdict = engine.handler(job.kind())
                .map(handler -> handler.reconcile(job, Math.max(1, job.attemptCount()),
                        AttemptKeys.of(job.jobId(), Math.max(1, job.attemptCount()))))
                .orElseGet(() -> Reconciliation.uncertain(JobEngine.NO_HANDLER, "No handler is registered."));
        if (!(verdict instanceof Reconciliation.Clean)) {
            throw new JobException(JobErrors.JOB_NOT_REVIEWABLE,
                    "The evidence of this job is still uncertain, so it cannot run again. Close it as failed instead.",
                    jobId);
        }
        Instant now = clock.instant();
        Boolean changed = transactions.execute(status -> {
            if (!repository.reviewRetry(context.workspaceId(), jobId, now)) {
                return false;
            }
            record(context, job, "JOB_REVIEW_RETRIED", Map.of("maxAttempts", job.maxAttempts() + 1), now);
            return true;
        });
        if (!Boolean.TRUE.equals(changed)) {
            throw new JobException(JobErrors.JOB_NOT_REVIEWABLE, "The job changed while it was being reviewed.", jobId);
        }
        afterCreate.accept(jobId);
        return find(context, jobId);
    }

    @Override
    public JobView reviewClose(WorkspaceContext context, JobId jobId) {
        access.require(context, Permission.JOB_REVIEW);
        JobView job = reviewable(context, jobId);
        Instant now = clock.instant();
        Boolean changed = transactions.execute(status -> {
            if (!repository.reviewClose(context.workspaceId(), jobId, now)) {
                return false;
            }
            record(context, job, "JOB_REVIEW_CLOSED", Map.of("failureCode",
                    job.failureCode() == null ? "JOB_REVIEW_CLOSED" : job.failureCode()), now);
            return true;
        });
        if (!Boolean.TRUE.equals(changed)) {
            throw new JobException(JobErrors.JOB_NOT_REVIEWABLE, "The job changed while it was being reviewed.", jobId);
        }
        return find(context, jobId);
    }

    private JobView reviewable(WorkspaceContext context, JobId jobId) {
        JobView job = repository.find(context.workspaceId(), jobId)
                .orElseThrow(() -> new JobException(JobErrors.JOB_NOT_FOUND, "The job does not exist.", jobId));
        if (job.state() != JobState.RECOVERY_REQUIRED) {
            throw new JobException(JobErrors.JOB_NOT_REVIEWABLE, "Only a job that needs review can be reviewed.", jobId);
        }
        return job;
    }

    private void record(WorkspaceContext context, JobView job, String type, Map<String, Object> details, Instant now) {
        engine.history().record(job.workspaceId(), job.jobId(), job.kind(), type, details, context.principal(),
                context.correlationId(), now);
    }

    // --- Queries -------------------------------------------------------------------------------

    @Override
    public JobView find(WorkspaceContext context, JobId jobId) {
        access.require(context, Permission.JOB_READ);
        return repository.find(context.workspaceId(), jobId)
                .orElseThrow(() -> new JobException(JobErrors.JOB_NOT_FOUND, "The job does not exist.", jobId));
    }

    @Override
    public Page<JobView> list(WorkspaceContext context, JobState state, PageRequest page) {
        access.require(context, Permission.JOB_READ);
        return repository.list(context.workspaceId(), state, page);
    }

    @Override
    public Page<JobView> listFor(WorkspaceContext context, JobKind kind, UUID subjectId, JobState state,
            Instant createdFrom, Instant createdTo, PageRequest page) {
        access.require(context, Permission.JOB_READ);
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(subjectId, "subjectId");
        return repository.listFor(context.workspaceId(), kind, subjectId, state, createdFrom, createdTo, page);
    }

    @Override
    public Optional<JobView> latestFor(WorkspaceContext context, JobKind kind, UUID subjectId) {
        access.require(context, Permission.JOB_READ);
        return repository.latestFor(context.workspaceId(), kind, subjectId);
    }

    @Override
    public List<JobAttemptView> attempts(WorkspaceContext context, JobId jobId) {
        find(context, jobId);
        return repository.attempts(jobId);
    }

    @Override
    public List<JobEventView> events(WorkspaceContext context, JobId jobId, long afterSequence, int limit) {
        find(context, jobId);
        if (afterSequence < 0) {
            throw new IllegalArgumentException("afterSequence must be 0 or more");
        }
        return repository.events(jobId, afterSequence, Math.max(1, Math.min(limit, MAX_EVENTS)));
    }

    private static AccountId accountOf(Principal principal) {
        return principal instanceof Principal.AccountPrincipal account ? account.accountId() : null;
    }
}
