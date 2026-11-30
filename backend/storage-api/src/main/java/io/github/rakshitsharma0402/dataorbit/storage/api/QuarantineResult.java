package io.github.rakshitsharma0402.dataorbit.storage.api;

import java.util.Objects;

/**
 * A verified, finalized quarantine copy (handbook chapter 27).
 *
 * @param reference the finalized quarantine object
 * @param sizeBytes the copy's verified size in bytes
 * @param sha256Checksum the copy's verified SHA-256
 */
public record QuarantineResult(StorageReference reference, long sizeBytes, String sha256Checksum) {

    public QuarantineResult {
        Objects.requireNonNull(reference, "reference");
        Checks.requireNonNegative(sizeBytes, "sizeBytes");
        Checks.requireSha256(sha256Checksum, "sha256Checksum");
    }
}
