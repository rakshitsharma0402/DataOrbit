package io.github.rakshitsharma0402.dataorbit.status;

import java.util.Objects;
import java.util.UUID;

/**
 * Ownership of one upload attempt (handbook chapter 07, ADR-0002). Every command after the claim
 * must name the same dataset, attempt and run owner, or it changes nothing.
 *
 * @param datasetId the dataset being uploaded
 * @param attemptId a new UUID for this full-file attempt
 * @param owner the run that owns the attempt
 */
public record UploadClaim(UUID datasetId, UUID attemptId, ApplicationRunId owner) {

    public UploadClaim {
        Objects.requireNonNull(datasetId, "datasetId");
        Objects.requireNonNull(attemptId, "attemptId");
        Objects.requireNonNull(owner, "owner");
    }
}
