package io.github.rakshitsharma0402.dataorbit.status;

import java.util.Objects;
import java.util.UUID;

/**
 * A dataset that may be downloaded: STORED, with its retained copy and the facts to check it by
 * (API-02).
 *
 * @param datasetId the dataset
 * @param retained the retained copy in its tier
 * @param safeFilename the sanitized filename for the attachment
 * @param sizeBytes the recorded size
 * @param sha256 the recorded SHA-256
 */
public record StoredDataset(UUID datasetId, ObjectLocation retained, String safeFilename, long sizeBytes, String sha256) {

    public StoredDataset {
        Objects.requireNonNull(datasetId, "datasetId");
        Objects.requireNonNull(retained, "retained");
        Objects.requireNonNull(safeFilename, "safeFilename");
        Objects.requireNonNull(sha256, "sha256");
    }
}
