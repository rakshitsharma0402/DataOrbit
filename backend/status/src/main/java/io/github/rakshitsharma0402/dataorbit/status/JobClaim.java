package io.github.rakshitsharma0402.dataorbit.status;

import java.util.Objects;
import java.util.UUID;

/**
 * Ownership of one processing job (handbook chapter 11, ADR-0002). Every command after the claim
 * must name the same dataset, job and run owner, or it changes nothing.
 *
 * @param datasetId the dataset being processed
 * @param jobId a new UUID for this Execute attempt
 * @param owner the run that owns the job
 */
public record JobClaim(UUID datasetId, UUID jobId, ApplicationRunId owner) {

    public JobClaim {
        Objects.requireNonNull(datasetId, "datasetId");
        Objects.requireNonNull(jobId, "jobId");
        Objects.requireNonNull(owner, "owner");
    }
}
