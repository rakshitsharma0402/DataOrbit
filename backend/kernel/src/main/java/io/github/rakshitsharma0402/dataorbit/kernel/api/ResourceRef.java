package io.github.rakshitsharma0402.dataorbit.kernel.api;

import java.util.Objects;
import java.util.UUID;

/**
 * Names a resource in errors, events and permission checks without carrying its data.
 *
 * @param type the resource type in upper snake case, for example {@code ASSET}
 * @param id   the resource's identifier
 */
public record ResourceRef(String type, UUID id) {

    public ResourceRef {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(id, "id");
        if (!type.matches("[A-Z][A-Z0-9_]{0,63}")) {
            throw new IllegalArgumentException("type must be upper snake case");
        }
    }

    /** A reference to the resource a typed identifier names. */
    public static ResourceRef of(String type, TypedId id) {
        return new ResourceRef(type, id.value());
    }
}
