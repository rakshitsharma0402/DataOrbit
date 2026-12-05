package io.github.rakshitsharma0402.dataorbit.status;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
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
 * <p>COMPLETED is reached only through the final outcome commands, {@link #commitStored} and
 * {@link #commitQuarantined}. Each is one transaction that completes the job, records the dataset's
 * disposition and retained copy, appends the event and creates the maintenance tasks, or changes
 * nothing at all (DB-01). Nothing is deleted here: staging cleanup is left to those tasks.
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
     * Creates a new job in PENDING for a controlled manual retry (handbook chapters 11 and 18). The
     * dataset must be STAGED with disposition NONE, and every earlier job must be FAILED with none
     * blocked for review, so a retry never overlaps an active job or an attempt whose evidence is
     * uncertain. Earlier jobs and their events stay as history. Of concurrent retries for one
     * dataset, exactly one succeeds.
     */
    void claimRetry(JobClaim claim);

    /**
     * Active jobs whose run owner is not {@code current}: work that an earlier run left unfinished
     * (handbook chapter 18). Read-only.
     */
    List<ProcessingJob> findInterrupted(ApplicationRunId current);

    /**
     * Takes over an earlier run's active job for reconciliation. The update is fenced on the job, its
     * dataset, its state and its previous owner, and records a {@code JOB_RECONCILING} event. From
     * then on the previous owner's claim can never commit anything.
     *
     * @return the claim now owned by {@code owner}
     */
    JobClaim takeOver(ProcessingJob interrupted, ApplicationRunId owner);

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

    /**
     * As {@link #fail}, and also blocks any retry of the dataset: the evidence an interrupted run
     * left behind could not be verified, so every object is kept for review (handbook chapter 18).
     */
    void failForReview(JobClaim claim, JobState from, String safeDiagnostic);

    /** How long an invalid file stays in quarantine before it may expire (handbook chapter 13). */
    Duration QUARANTINE_RETENTION = Duration.ofDays(7);

    /**
     * CLASSIFYING → STORING, recording the classification provenance on the job: the policy
     * revision, the classified size and the chosen tier, with the time of this commit.
     */
    void recordClassification(JobClaim claim, ClassificationProvenance provenance);

    /**
     * STORING → COMPLETED, and the dataset from disposition NONE to STORED with the verified copy in
     * the job's recorded tier, plus a PENDING staging-cleanup task for the staged object. The copy's
     * size and SHA-256 must equal the staged facts.
     */
    void commitStored(JobClaim claim, VerifiedCopy retained);

    /**
     * QUARANTINING → COMPLETED, and the dataset from disposition NONE to QUARANTINED with the
     * verified quarantine copy and an expiry exactly {@link #QUARANTINE_RETENTION} after this commit,
     * plus a PENDING staging-cleanup task and a quarantine-expiry task due at that expiry. The copy's
     * size and SHA-256 must equal the staged facts.
     *
     * @param issueCodes the validation issue codes, recorded in the event; never CSV content
     * @return the persisted expiry
     */
    Instant commitQuarantined(JobClaim claim, VerifiedCopy quarantined, List<String> issueCodes);

    /** The job's committed facts, if it exists. */
    Optional<ProcessingJob> find(UUID jobId);
}
