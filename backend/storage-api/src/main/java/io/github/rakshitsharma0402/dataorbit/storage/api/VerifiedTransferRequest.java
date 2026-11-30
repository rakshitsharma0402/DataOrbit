package io.github.rakshitsharma0402.dataorbit.storage.api;

import java.util.Objects;
import java.util.UUID;

/**
 * Asks Storage to copy a staged object into a retention tier, verifying it before finalizing
 * (handbook chapters 10 and 27). The source is never removed by this operation.
 *
 * @param datasetId the dataset being retained
 * @param sourceReference the staged object to copy
 * @param destinationTier the tier chosen by Classification
 * @param expectedSha256 the checksum recorded at staging; the destination must match it
 */
public record VerifiedTransferRequest(
        UUID datasetId, StorageReference sourceReference, StorageTier destinationTier, String expectedSha256) {

    public VerifiedTransferRequest {
        Objects.requireNonNull(datasetId, "datasetId");
        Objects.requireNonNull(sourceReference, "sourceReference");
        Objects.requireNonNull(destinationTier, "destinationTier");
        Checks.requireSha256(expectedSha256, "expectedSha256");
    }
}
