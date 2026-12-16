package io.github.rakshitsharma0402.dataorbit.quality.domain;

import java.math.BigDecimal;

/**
 * The value of one column in the current record, shared by the column's profile and every rule on
 * it, so each value is looked up once and read as a number or as text at most once per record.
 */
final class FieldSlot {

    private final String name;
    private ColumnStats stats;
    private long record = -1;
    private Object value;
    private boolean numberRead;
    private BigDecimal number;
    // 0: not read yet, 1: a plain decimal held in unscaled/scale, 2: not a plain decimal.
    private byte plain;
    private long unscaled;
    private int scale;
    private String text;

    FieldSlot(String name) {
        this.name = name;
    }

    String name() {
        return name;
    }

    ColumnStats stats() {
        return stats;
    }

    void profile(ColumnStats columnStats) {
        this.stats = columnStats;
    }

    /** Sets the value of the record numbered {@code recordNumber}. */
    void set(long recordNumber, Object newValue) {
        record = recordNumber;
        value = newValue;
        numberRead = false;
        number = null;
        plain = 0;
        text = null;
    }

    /** Whether the record numbered {@code recordNumber} has this column. */
    boolean presentIn(long recordNumber) {
        return record == recordNumber;
    }

    Object value() {
        return value;
    }

    boolean isEmpty() {
        return Values.isEmpty(value);
    }

    /** The value as an exact decimal, or {@code null} if it is nested or not a number. */
    BigDecimal number() {
        if (!numberRead) {
            numberRead = true;
            number = isPlain() ? BigDecimal.valueOf(unscaled, scale)
                    : Values.isNested(value) ? null : Values.number(value);
        }
        return number;
    }

    /**
     * Whether the value is text holding a plain decimal of at most 18 digits, then readable without
     * allocation as {@link #unscaled()} and {@link #scale()}: the same unscaled value and scale as
     * {@link #number()}.
     */
    boolean isPlain() {
        if (plain == 0) {
            plain = 2;
            if (value instanceof String string) {
                int last = string.length() - 1;
                // strip() returns the same string when there is nothing to remove; skip its scan then.
                String trimmed = last >= 0 && !Character.isWhitespace(string.charAt(0))
                        && !Character.isWhitespace(string.charAt(last)) ? string : string.strip();
                if (!trimmed.isEmpty() && trimmed.length() <= 100 && Values.plainDecimal(trimmed, this)) {
                    plain = 1;
                }
            }
        }
        return plain == 1;
    }

    long unscaled() {
        return unscaled;
    }

    int scale() {
        return scale;
    }

    /** Called by {@link Values#plainDecimal(String, FieldSlot)} with the parsed value. */
    void plainValue(long parsedUnscaled, int parsedScale) {
        unscaled = parsedUnscaled;
        scale = parsedScale;
    }

    /** The value as text, as rules compare it. */
    String text() {
        if (text == null) {
            text = Values.text(value);
        }
        return text;
    }
}
