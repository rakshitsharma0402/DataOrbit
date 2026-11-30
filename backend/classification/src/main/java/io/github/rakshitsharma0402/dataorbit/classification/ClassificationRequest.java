package io.github.rakshitsharma0402.dataorbit.classification;

import java.util.Objects;
import java.util.UUID;

/**
 * Asks for the tier of one valid dataset (handbook chapter 09).
 *
 * @param datasetId the dataset being classified
 * @param sizeBytes its exact verified size in bytes, at least 0
 */
public record ClassificationRequest(UUID datasetId, long sizeBytes) {

    public ClassificationRequest {
        Objects.requireNonNull(datasetId, "datasetId");
        if (sizeBytes < 0) {
            throw new IllegalArgumentException("sizeBytes must not be negative, was " + sizeBytes);
        }
    }
}
