package io.github.rakshitsharma0402.dataorbit.storage.api;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * The result of a read-only inspection: evidence for each object found or expected (handbook
 * chapter 10). Producing it never deletes or changes anything.
 *
 * @param datasetId the dataset inspected
 * @param objects one entry per object; copied, never {@code null} elements
 */
public record StorageInspection(UUID datasetId, List<ObjectEvidence> objects) {

    public StorageInspection {
        Objects.requireNonNull(datasetId, "datasetId");
        Objects.requireNonNull(objects, "objects");
        objects = List.copyOf(objects);
    }
}
