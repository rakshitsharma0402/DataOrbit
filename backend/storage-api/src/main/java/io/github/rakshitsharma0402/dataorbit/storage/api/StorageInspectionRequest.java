package io.github.rakshitsharma0402.dataorbit.storage.api;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Asks for read-only evidence about one dataset's objects (handbook chapters 10 and 27).
 *
 * <p>Inspection reports every expected object and also discovers objects the database never
 * recorded, such as an interrupted attempt's {@code .part} file; an empty list asks for discovery
 * only.
 *
 * @param datasetId the dataset to inspect
 * @param expectedObjects the objects the database records for it; copied, never {@code null} elements
 */
public record StorageInspectionRequest(UUID datasetId, List<StorageReference> expectedObjects) {

    public StorageInspectionRequest {
        Objects.requireNonNull(datasetId, "datasetId");
        Objects.requireNonNull(expectedObjects, "expectedObjects");
        // List.copyOf rejects null elements and stops callers changing the list afterwards.
        expectedObjects = List.copyOf(expectedObjects);
    }
}
