package io.github.rakshitsharma0402.dataorbit.ingestion;

import java.util.Objects;
import java.util.UUID;

import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;

/**
 * A verified, durably recorded staged upload (handbook chapter 07). Returned only after the STAGED
 * metadata has committed.
 *
 * @param datasetId the dataset
 * @param stagedReference the staged object; internal, never exposed over HTTP
 * @param safeFilename the sanitized filename
 * @param sizeBytes the actual streamed size
 * @param sha256Checksum the lower-case hex SHA-256 of the staged bytes
 */
public record UploadResult(
        UUID datasetId, StorageReference stagedReference, String safeFilename, long sizeBytes, String sha256Checksum) {

    public UploadResult {
        Objects.requireNonNull(datasetId, "datasetId");
        Objects.requireNonNull(stagedReference, "stagedReference");
        Objects.requireNonNull(safeFilename, "safeFilename");
        Objects.requireNonNull(sha256Checksum, "sha256Checksum");
    }
}
