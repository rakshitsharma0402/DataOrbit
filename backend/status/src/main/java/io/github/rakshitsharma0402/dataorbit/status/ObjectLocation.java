package io.github.rakshitsharma0402.dataorbit.status;

import java.util.Objects;

/**
 * A stored object as persisted: its storage provider and object key, never a filesystem path. It
 * carries the same two values as the Storage API's {@code StorageReference}, which this foundational
 * module cannot depend on (handbook chapter 05, decision BA).
 *
 * @param provider the storage provider, for example {@code local}
 * @param objectKey the provider's key for the object
 */
public record ObjectLocation(String provider, String objectKey) {

    public ObjectLocation {
        requireNotBlank(provider, "provider");
        requireNotBlank(objectKey, "objectKey");
    }

    private static void requireNotBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }
}
