package io.github.rakshitsharma0402.dataorbit.execution.application;

import io.github.rakshitsharma0402.dataorbit.execution.api.AttemptState;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobAttemptView;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobEventView;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobKind;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobState;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobView;
import io.github.rakshitsharma0402.dataorbit.execution.api.NewJob;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Page;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence of {@code execution_jobs}, {@code execution_job_attempts} and
 * {@code execution_job_events}. Every state change is one conditional update that names the state it
 * leaves (and, for a running job, the attempt and the owner run); it reports whether exactly one row
 * changed, and zero rows is a conflict, never a silent success.
 */
public interface JobRepository {

    /** A claimed attempt (T2). */
    record Claimed(JobView job, int attempt, Instant deadlineAt) {
    }

    /** A running job whose attempt's owner run is gone, or was already marked interrupted. */
    record Orphan(JobId jobId, int attempt, UUID ownerRunId, AttemptState attemptState) {
    }

    /** How a running attempt ends. */
    record Ending(JobState jobState, AttemptState attemptState, String failureCode, String safeDiagnostic,
            Boolean retryable, Instant nextAttemptAt) {
    }

    /** T1: inserts a QUEUED job; false if the subject already has an active job. */
    boolean insert(JobId jobId, NewJob job, int maxAttempts, int timeoutSeconds, AccountId createdBy, Instant now);

    Optional<JobView> find(WorkspaceId workspaceId, JobId jobId);

    /** The job in any workspace; for the executor only. */
    Optional<JobView> find(JobId jobId);

    Page<JobView> list(WorkspaceId workspaceId, JobState state, PageRequest page);

    Optional<JobView> latestFor(WorkspaceId workspaceId, JobKind kind, UUID subjectId);

    Page<JobView> listFor(WorkspaceId workspaceId, JobKind kind, UUID subjectId, JobState state, Instant createdFrom,
            Instant createdTo, PageRequest page);

    List<JobAttemptView> attempts(JobId jobId);

    Optional<JobAttemptView> attempt(JobId jobId, int attempt);

    List<JobEventView> events(JobId jobId, long afterSequence, int limit);

    /** Appends one entry to the job's history. */
    void appendEvent(JobId jobId, WorkspaceId workspaceId, String type, Map<String, Object> payload, Instant now);

    /**
     * T2: the oldest QUEUED job without a cancel request and with attempts left becomes RUNNING with a
     * new attempt owned by {@code run}. Skips rows another transaction holds.
     */
    Optional<Claimed> claimNext(ApplicationRunId run, Instant now);

    /** IDs of RETRY_PENDING jobs due at {@code now}. */
    List<JobId> dueRetries(Instant now, int limit);

    /** T10: RETRY_PENDING and due, without a cancel request → QUEUED. */
    boolean requeue(JobId jobId, Instant now);

    /** T4: records a step, fenced on job, attempt and owner run. */
    boolean step(JobId jobId, int attempt, ApplicationRunId run, String step, Instant now);

    /**
     * T5 to T9 for a live attempt: fenced on RUNNING, the attempt and the owner run, and with
     * {@code requireNoCancel} also on {@code cancel_requested = false}. Ends the attempt in the same
     * statement sequence.
     */
    boolean finishRunning(JobId jobId, int attempt, ApplicationRunId run, boolean requireNoCancel, Ending ending,
            Instant now);

    /** Sets {@code cancel_requested} on a RUNNING job; false if it is not running. */
    boolean requestCancel(WorkspaceId workspaceId, JobId jobId, Instant now);

    /** T3 or T11: {@code from} (QUEUED or RETRY_PENDING) → CANCELLED. */
    boolean cancelWaiting(WorkspaceId workspaceId, JobId jobId, JobState from, Instant now);

    /** T12: RECOVERY_REQUIRED → QUEUED with one more attempt allowed. */
    boolean reviewRetry(WorkspaceId workspaceId, JobId jobId, Instant now);

    /** T13: RECOVERY_REQUIRED → FAILED. */
    boolean reviewClose(WorkspaceId workspaceId, JobId jobId, Instant now);

    /** RUNNING jobs whose current attempt belongs to another run, or is already INTERRUPTED. */
    List<Orphan> orphans(ApplicationRunId currentRun);

    /** Marks a RUNNING attempt of a gone run INTERRUPTED; the job stays RUNNING until reconciled. */
    boolean interrupt(JobId jobId, int attempt, UUID staleOwner, Instant now);

    /**
     * T5, T6, T7 or T9 after reconciliation: fenced on RUNNING, the attempt number and an
     * INTERRUPTED attempt. The attempt keeps its INTERRUPTED state.
     */
    boolean finishInterrupted(JobId jobId, int attempt, Ending ending, Instant now);
}
