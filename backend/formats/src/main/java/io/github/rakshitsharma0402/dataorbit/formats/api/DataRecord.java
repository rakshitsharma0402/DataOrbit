package io.github.rakshitsharma0402.dataorbit.formats.api;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * One record read from a file: field values by name, in file order. CSV values are strings (empty
 * for an empty field); JSON values are {@code String}, {@code Boolean}, {@code Long},
 * {@code java.math.BigInteger}, {@code Double}, {@code java.math.BigDecimal}, {@code null}, or for
 * nested values a {@code Map} or {@code List} of these; Parquet values are the Java values DuckDB
 * returns.
 *
 * @param line   the one-based line where the record begins, or the record's position for formats
 *               without lines
 * @param values the values by field name, in order
 */
public record DataRecord(long line, Map<String, Object> values) {

    public DataRecord {
        Objects.requireNonNull(values, "values");
        values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
    }
}
