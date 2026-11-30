package io.github.rakshitsharma0402.dataorbit.storage.api;

import java.util.Objects;

/**
 * A verified, finalized copy in a retention tier (handbook chapter 27).
 *
 * @param destinationReference the finalized destination object
 * @param tier the tier the object was placed in
 * @param sizeBytes the destination's verified size in bytes
 * @param sha256Checksum the destination's verified SHA-256
 */
public record VerifiedTransferResult(
        StorageReference destinationReference, StorageTier tier, long sizeBytes, String sha256Checksum) {

    public VerifiedTransferResult {
        Objects.requireNonNull(destinationReference, "destinationReference");
        Objects.requireNonNull(tier, "tier");
        Checks.requireNonNegative(sizeBytes, "sizeBytes");
        Checks.requireSha256(sha256Checksum, "sha256Checksum");
    }
}
