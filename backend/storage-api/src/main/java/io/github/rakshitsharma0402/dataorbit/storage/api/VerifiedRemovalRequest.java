package io.github.rakshitsharma0402.dataorbit.storage.api;

import java.util.Objects;

/**
 * Authorizes removal of one finalized object, such as a purged asset version (ADR-0018). The caller
 * has already decided that the object may go; Storage removes it only when what is stored matches
 * the evidence the caller recorded.
 *
 * @param reference the exact object to remove
 * @param expectedSizeBytes the size the object must have
 * @param expectedSha256 the checksum the object must have
 */
public record VerifiedRemovalRequest(StorageReference reference, long expectedSizeBytes, String expectedSha256) {

    public VerifiedRemovalRequest {
        Objects.requireNonNull(reference, "reference");
        Checks.requireNonNegative(expectedSizeBytes, "expectedSizeBytes");
        Checks.requireSha256(expectedSha256, "expectedSha256");
    }
}
