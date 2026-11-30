package io.github.rakshitsharma0402.dataorbit.storage.api;

import java.util.Objects;
import java.util.UUID;

/**
 * Asks Storage to stream one upload attempt's bytes into staging (handbook chapters 10 and 27).
 *
 * <p>The handbook's approved shape is {@code (datasetId, originalFilename, maximumAllowedBytes)}.
 * {@code uploadAttemptId} completes it: staging objects are attempt-owned, and their keys are built
 * from the dataset and attempt identities (ADR-0003). The original filename is untrusted metadata;
 * it is never part of an object key.
 *
 * @param datasetId the dataset the bytes belong to
 * @param uploadAttemptId the upload attempt that owns the staged object
 * @param originalFilename the filename the user supplied; untrusted, possibly blank
 * @param maximumAllowedBytes the cap on actual bytes read from the stream; must be positive
 */
public record StagingRequest(
        UUID datasetId, UUID uploadAttemptId, String originalFilename, long maximumAllowedBytes) {

    public StagingRequest {
        Objects.requireNonNull(datasetId, "datasetId");
        Objects.requireNonNull(uploadAttemptId, "uploadAttemptId");
        Objects.requireNonNull(originalFilename, "originalFilename");
        Checks.requirePositive(maximumAllowedBytes, "maximumAllowedBytes");
    }
}
