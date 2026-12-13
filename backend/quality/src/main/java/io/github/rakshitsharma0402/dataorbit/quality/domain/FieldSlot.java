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
            number = Values.isNested(value) ? null : Values.number(value);
        }
        return number;
    }

    /** The value as text, as rules compare it. */
    String text() {
        if (text == null) {
            text = Values.text(value);
        }
        return text;
    }
}
