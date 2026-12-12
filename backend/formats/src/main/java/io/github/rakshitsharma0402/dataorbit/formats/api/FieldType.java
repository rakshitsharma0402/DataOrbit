package io.github.rakshitsharma0402.dataorbit.formats.api;

/**
 * The type of a field in a detected schema. Detection picks the narrowest type that fits every
 * non-null value seen: {@code INTEGER} widens to {@code NUMBER}; any other mix is {@code STRING} for
 * text formats. A field with only null or empty values is {@code UNKNOWN}.
 */
public enum FieldType {
    BOOLEAN,
    INTEGER,
    NUMBER,
    DATE,
    TIMESTAMP,
    STRING,
    BINARY,
    OBJECT,
    ARRAY,
    UNKNOWN
}
