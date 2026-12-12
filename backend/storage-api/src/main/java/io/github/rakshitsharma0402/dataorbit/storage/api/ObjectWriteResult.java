package io.github.rakshitsharma0402.dataorbit.storage.api;

import java.util.Objects;

/**
 * A finalized workspace object and the evidence measured while it was written (ADR-0018).
 *
 * @param reference the finalized object, to be recorded by the caller
 * @param sizeBytes the actual number of bytes written
 * @param sha256 the SHA-256 of those bytes, as 64 lowercase hexadecimal characters
 */
public record ObjectWriteResult(StorageReference reference, long sizeBytes, String sha256) {

    public ObjectWriteResult {
        Objects.requireNonNull(reference, "reference");
        Checks.requireNonNegative(sizeBytes, "sizeBytes");
        Checks.requireSha256(sha256, "sha256");
    }
}
