package io.github.rakshitsharma0402.dataorbit.status;

import java.util.Optional;
import java.util.UUID;

/**
 * Transactional commands for a processing job's lifecycle (handbook chapters 11, 13 and 27).
 *
 * <p>Each command is one short transaction that holds no file I/O. Every state change is conditional
 * on the dataset, the job, its expected state and its run owner, and succeeds only if exactly one
 * row changed. The change and its processing event commit together or not at all (DB-02). A command
 * that cannot apply changes nothing and throws {@link DatasetNotFoundException} or
 * {@link JobConflictException}.
 *
 * <p>COMPLETED is reached only through the final outcome commands, which also record the dataset's
 * disposition in the same transaction; this interface never completes a job on its own.
 */
public interface JobCommands {

    /** The longest safe diagnostic, in characters (the schema's limit). */
    int MAX_SAFE_DIAGNOSTIC_LENGTH = 1000;

    /**
     * Creates the job in PENDING, owned by the claim. The dataset must be STAGED with disposition
     * NONE and have no job yet; of concurrent claims for one dataset, exactly one succeeds (JOB-01).
     * A dataset whose earlier job failed is processed again only through a controlled retry.
     */
    void claim(JobClaim claim);

    /**
     * Moves the claim's job from {@code from} to the active state {@code to}.
     *
     * @throws IllegalArgumentException if {@code from} cannot move to {@code to}, or {@code to} is
     *     terminal; nothing is sent to the database
     */
    void advance(JobClaim claim, JobState from, JobState to);

    /**
     * Moves the claim's job from the active state {@code from} to FAILED with a safe diagnostic.
     * Staging and any copies are left for reconciliation.
     *
     * @param safeDiagnostic fixed text that names no path, CSV content or exception detail; at most
     *     {@link #MAX_SAFE_DIAGNOSTIC_LENGTH} characters
     */
    void fail(JobClaim claim, JobState from, String safeDiagnostic);

    /** The job's committed facts, if it exists. */
    Optional<ProcessingJob> find(UUID jobId);
}
