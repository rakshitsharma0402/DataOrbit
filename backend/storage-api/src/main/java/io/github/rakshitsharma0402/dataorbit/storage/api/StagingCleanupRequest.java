package io.github.rakshitsharma0402.dataorbit.storage.api;

import java.util.Objects;
import java.util.UUID;

/**
 * Authorizes removal of a staged source after its retained copy is durably committed (handbook
 * chapters 10 and 27).
 *
 * <p>A filename alone can never authorize deletion: the request names the exact staged object, the
 * retained object that replaces it and the checksum both must have. Abandoned {@code .part} files are
 * not cleaned up through this request; they go through attempt-specific reconciliation.
 *
 * @param datasetId the dataset whose staging is being cleaned up
 * @param stagedReference the exact staged object to remove
 * @param retainedReference the retained copy that must exist with the same checksum; never the
 *     staged object itself
 * @param expectedSha256 the checksum both objects must have
 */
public record StagingCleanupRequest(
        UUID datasetId, StorageReference stagedReference, StorageReference retainedReference, String expectedSha256) {

    public StagingCleanupRequest {
        Objects.requireNonNull(datasetId, "datasetId");
        Objects.requireNonNull(stagedReference, "stagedReference");
        Objects.requireNonNull(retainedReference, "retainedReference");
        Checks.requireSha256(expectedSha256, "expectedSha256");
        if (stagedReference.equals(retainedReference)) {
            throw new IllegalArgumentException("retainedReference must differ from stagedReference");
        }
    }
}
