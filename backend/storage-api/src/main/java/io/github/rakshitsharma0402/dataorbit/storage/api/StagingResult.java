package io.github.rakshitsharma0402.dataorbit.storage.api;

import java.util.Objects;
import java.util.UUID;

/**
 * A finalized staging object and the evidence measured while it was written (handbook chapter 27).
 *
 * @param datasetId the dataset the object belongs to
 * @param reference the finalized staging object
 * @param safeFilename the sanitized filename, kept as database metadata only
 * @param sizeBytes the actual number of bytes written
 * @param sha256Checksum the SHA-256 of those bytes, as 64 lowercase hexadecimal characters
 */
public record StagingResult(
        UUID datasetId, StorageReference reference, String safeFilename, long sizeBytes, String sha256Checksum) {

    public StagingResult {
        Objects.requireNonNull(datasetId, "datasetId");
        Objects.requireNonNull(reference, "reference");
        Checks.requireNotBlank(safeFilename, "safeFilename");
        Checks.requireNonNegative(sizeBytes, "sizeBytes");
        Checks.requireSha256(sha256Checksum, "sha256Checksum");
    }
}
