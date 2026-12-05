package io.github.rakshitsharma0402.dataorbit.status;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A dataset as the inventory and detail reads show it: committed facts only, with no storage
 * reference, owner or attempt.
 *
 * @param datasetId the dataset
 * @param originalFilename the untrusted filename the user supplied, as metadata
 * @param safeFilename the sanitized filename, once STAGED, otherwise {@code null}
 * @param declaredSizeBytes the declared size
 * @param sizeBytes the staged size, once STAGED, otherwise {@code null}
 * @param sha256 the staged SHA-256, once STAGED, otherwise {@code null}
 * @param uploadState the upload state
 * @param disposition the dataset disposition
 * @param storageTier the tier, only while STORED, otherwise {@code null}
 * @param quarantineExpiresAt the persisted quarantine expiry, once quarantined, otherwise {@code null}
 * @param createdAt when the dataset was initialized
 * @param updatedAt when the dataset last changed
 */
public record DatasetView(
        UUID datasetId,
        String originalFilename,
        String safeFilename,
        long declaredSizeBytes,
        Long sizeBytes,
        String sha256,
        UploadState uploadState,
        Disposition disposition,
        RetentionTier storageTier,
        Instant quarantineExpiresAt,
        Instant createdAt,
        Instant updatedAt) {

    public DatasetView {
        Objects.requireNonNull(datasetId, "datasetId");
        Objects.requireNonNull(originalFilename, "originalFilename");
        Objects.requireNonNull(uploadState, "uploadState");
        Objects.requireNonNull(disposition, "disposition");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
    }
}
