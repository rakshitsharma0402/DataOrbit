package io.github.rakshitsharma0402.dataorbit.storage.api;

import java.util.Objects;
import java.util.UUID;

/**
 * Asks Storage to copy an invalid but accepted staged file into isolated quarantine, verifying it
 * before finalizing (handbook chapters 10 and 27). The staged source is never removed by this
 * operation.
 *
 * @param datasetId the dataset being quarantined
 * @param sourceReference the staged object to copy
 * @param expectedSha256 the checksum recorded at staging; the quarantine copy must match it
 */
public record QuarantineRequest(UUID datasetId, StorageReference sourceReference, String expectedSha256) {

    public QuarantineRequest {
        Objects.requireNonNull(datasetId, "datasetId");
        Objects.requireNonNull(sourceReference, "sourceReference");
        Checks.requireSha256(expectedSha256, "expectedSha256");
    }
}
