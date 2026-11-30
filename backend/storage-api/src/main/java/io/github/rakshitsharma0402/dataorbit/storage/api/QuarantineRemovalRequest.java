package io.github.rakshitsharma0402.dataorbit.storage.api;

import java.util.Objects;
import java.util.UUID;

/**
 * Authorizes removal of an expired quarantine object (handbook chapters 10 and 27). Expiry
 * eligibility is decided before this request is made; Storage checks identity and checksum.
 *
 * @param datasetId the dataset whose quarantine copy is being removed
 * @param quarantineReference the exact quarantine object to remove
 * @param expectedSha256 the checksum the object must have
 */
public record QuarantineRemovalRequest(UUID datasetId, StorageReference quarantineReference, String expectedSha256) {

    public QuarantineRemovalRequest {
        Objects.requireNonNull(datasetId, "datasetId");
        Objects.requireNonNull(quarantineReference, "quarantineReference");
        Checks.requireSha256(expectedSha256, "expectedSha256");
    }
}
