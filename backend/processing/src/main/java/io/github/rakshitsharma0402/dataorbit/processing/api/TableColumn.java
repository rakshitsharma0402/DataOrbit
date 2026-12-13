package io.github.rakshitsharma0402.dataorbit.processing.api;

import io.github.rakshitsharma0402.dataorbit.formats.api.FieldType;
import java.util.Objects;

/**
 * One column of a table in a transformation session.
 *
 * @param name the column name, exactly as in the data
 * @param type the column's type in the terms of the formats module
 */
public record TableColumn(String name, FieldType type) {

    public TableColumn {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(type, "type");
    }
}
