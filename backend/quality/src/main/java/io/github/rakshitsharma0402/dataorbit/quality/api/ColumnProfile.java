package io.github.rakshitsharma0402.dataorbit.quality.api;

import java.util.Objects;

/**
 * The profile of one column (book 9.6: empty values, minimum and maximum).
 *
 * @param name       the column
 * @param emptyCount records where the value is missing, null or empty
 * @param numeric    whether every non-empty value is a number; minimum and maximum are then numeric
 * @param minimum    the smallest non-empty value as text (numbers in plain notation, text compared by
 *                   its first 256 characters and cut to them), or {@code null} without non-empty values
 * @param maximum    the largest, in the same form, or {@code null}
 */
public record ColumnProfile(String name, long emptyCount, boolean numeric, String minimum, String maximum) {

    public ColumnProfile {
        Objects.requireNonNull(name, "name");
    }
}
