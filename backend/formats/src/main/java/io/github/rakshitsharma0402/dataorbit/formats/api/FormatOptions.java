package io.github.rakshitsharma0402.dataorbit.formats.api;

import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * The declared options of a format, recorded with each asset version: for CSV the dialect
 * ({@code delimiter}: {@code ,} {@code ;} {@code |} or {@code tab}; {@code comments}: {@code none} or
 * {@code hash}). Other formats have none. A provider normalizes and checks options with
 * {@link DataFormatProvider#options(Map)}.
 *
 * @param values the option values by name, sorted
 */
public record FormatOptions(Map<String, String> values) {

    /** No options. */
    public static final FormatOptions NONE = new FormatOptions(Map.of());

    public FormatOptions {
        values = Map.copyOf(new TreeMap<>(Objects.requireNonNull(values, "values")));
    }
}
