package io.github.rakshitsharma0402.dataorbit.execution.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;

/** Creates, cancels and reviews jobs (specification 04, section 3). */
public interface JobCommands {

    /**
     * Creates a {@code QUEUED} job (T1) inside the caller's transaction, so the job exists only if the
     * caller's change commits. The caller has already checked its own permission (for example
     * {@code ingestion.create}).
     *
     * @throws JobException {@link JobErrors#JOB_CONFLICT} if the subject already has an active job
     * @throws IllegalStateException if no transaction is active
     */
    JobId create(WorkspaceContext context, NewJob job);

    /**
     * Cancels a job: at once when {@code QUEUED} or {@code RETRY_PENDING} (T3, T11); a
     * {@code RUNNING} job is asked to stop at its next safe point and ends {@code CANCELLED} (T8) or,
     * when its partial outputs cannot be proven gone, {@code RECOVERY_REQUIRED} (T9). Permission
     * {@code job.cancel}.
     *
     * @return the job after the request
     * @throws JobException {@link JobErrors#JOB_ALREADY_FINISHED} for a terminal job,
     *                      {@link JobErrors#JOB_NOT_REVIEWABLE} for a job waiting for review
     */
    JobView cancel(WorkspaceContext context, JobId jobId);

    /**
     * Confirmed review action "retry" (T12): asks the handler to re-examine the evidence and queues
     * one more attempt only when it is now clean. Permission {@code job.review}.
     *
     * @throws JobException {@link JobErrors#JOB_NOT_REVIEWABLE} if the job is not
     *                      {@code RECOVERY_REQUIRED} or its evidence is still uncertain
     */
    JobView reviewRetry(WorkspaceContext context, JobId jobId);

    /**
     * Confirmed review action "close as failed" (T13). Bytes stay where they are. Permission
     * {@code job.review}.
     *
     * @throws JobException {@link JobErrors#JOB_NOT_REVIEWABLE} if the job is not {@code RECOVERY_REQUIRED}
     */
    JobView reviewClose(WorkspaceContext context, JobId jobId);
}
