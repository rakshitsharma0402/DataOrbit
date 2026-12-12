package io.github.rakshitsharma0402.dataorbit.formats.api;

import java.util.Objects;

/**
 * One field of a schema.
 *
 * @param name     the field name as written in the file
 * @param type     the detected type
 * @param nullable whether a null, empty or missing value was seen
 */
public record SchemaField(String name, FieldType type, boolean nullable) {

    public SchemaField {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(type, "type");
    }
}
