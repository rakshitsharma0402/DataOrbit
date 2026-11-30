package io.github.rakshitsharma0402.dataorbit.storage.api;

import java.util.Objects;

/**
 * Asks Storage to open a trusted stored object for streaming (handbook chapter 27).
 *
 * @param reference the object to read, taken from trusted records such as PostgreSQL
 */
public record StorageReadRequest(StorageReference reference) {

    public StorageReadRequest {
        Objects.requireNonNull(reference, "reference");
    }
}
