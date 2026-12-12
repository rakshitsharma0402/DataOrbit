package io.github.rakshitsharma0402.dataorbit.storage.api;

import java.util.Objects;

/**
 * Asks Storage for evidence about one object, in either key layout (ADR-0018). Inspection never
 * changes anything.
 *
 * @param reference the object to inspect
 */
public record ObjectInspectionRequest(StorageReference reference) {

    public ObjectInspectionRequest {
        Objects.requireNonNull(reference, "reference");
    }
}
