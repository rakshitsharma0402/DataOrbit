package io.github.rakshitsharma0402.dataorbit.ingestion;

import java.util.Objects;
import java.util.UUID;

/**
 * Asks to stream one full upload attempt for an initialized dataset (handbook chapter 07).
 *
 * @param datasetId the dataset returned by initialize
 */
public record UploadRequest(UUID datasetId) {

    public UploadRequest {
        Objects.requireNonNull(datasetId, "datasetId");
    }
}
