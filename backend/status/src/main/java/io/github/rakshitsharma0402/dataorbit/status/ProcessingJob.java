package io.github.rakshitsharma0402.dataorbit.status;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A processing job's committed facts, as read from PostgreSQL.
 *
 * @param jobId the job
 * @param datasetId the dataset it processes
 * @param state the job state
 * @param owner the run that claimed the job
 * @param provenance the classification provenance, once the job has been classified, otherwise
 *     {@code null}
 * @param safeDiagnostic a fixed, safe explanation of an operational failure, or {@code null}
 * @param createdAt when the job was claimed
 * @param updatedAt when the job last changed
 * @param finishedAt when the job reached COMPLETED or FAILED, or {@code null} while active
 */
public record ProcessingJob(
        UUID jobId,
        UUID datasetId,
        JobState state,
        ApplicationRunId owner,
        ClassificationProvenance provenance,
        String safeDiagnostic,
        Instant createdAt,
        Instant updatedAt,
        Instant finishedAt) {

    public ProcessingJob {
        Objects.requireNonNull(jobId, "jobId");
        Objects.requireNonNull(datasetId, "datasetId");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (state.isTerminal() != (finishedAt != null)) {
            throw new IllegalArgumentException("finishedAt must be set exactly when the job is terminal");
        }
    }

    /** The claim that owns this job. */
    public JobClaim claim() {
        return new JobClaim(datasetId, jobId, owner);
    }
}
