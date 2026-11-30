package io.github.rakshitsharma0402.dataorbit.ingestion;

import java.util.Objects;
import java.util.UUID;

/**
 * The reserved dataset identity, stable across upload attempts and processing jobs.
 *
 * @param datasetId the new dataset's UUID
 */
public record UploadInitializationResult(UUID datasetId) {

    public UploadInitializationResult {
        Objects.requireNonNull(datasetId, "datasetId");
    }
}
