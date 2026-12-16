package io.github.rakshitsharma0402.dataorbit.quality.domain;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;

/**
 * How rules and profiles read record values of any format: a value is empty when it is missing,
 * {@code null} or the empty string; numbers are compared exactly as decimals; nested values are never
 * numbers and are compared by their text.
 */
public final class Values {

    private Values() {
    }

    /** Whether the value counts as missing. */
    public static boolean isEmpty(Object value) {
        return value == null || (value instanceof CharSequence text && text.isEmpty());
    }

    /** The value as text, as rules compare it. */
    public static String text(Object value) {
        if (value instanceof String text) {
            return text;
        }
        if (value instanceof BigDecimal decimal) {
            return decimal.toPlainString();
        }
        if (value instanceof Double || value instanceof Float) {
            BigDecimal decimal = number(value);
            return decimal == null ? String.valueOf(value) : decimal.toPlainString();
        }
        return String.valueOf(value);
    }

    /**
     * The value as an exact decimal, or {@code null} if it is not a number. Text is a number when it is
     * a plain or scientific decimal, surrounding spaces ignored, of at most 100 characters.
     */
    public static BigDecimal number(Object value) {
        return switch (value) {
            case BigDecimal decimal -> decimal;
            case BigInteger integer -> new BigDecimal(integer);
            case Long l -> BigDecimal.valueOf(l);
            case Integer i -> BigDecimal.valueOf(i);
            case Short s -> BigDecimal.valueOf(s);
            case Byte b -> BigDecimal.valueOf(b);
            case Double d -> Double.isFinite(d) ? new BigDecimal(Double.toString(d)) : null;
            case Float f -> Float.isFinite(f) ? new BigDecimal(Float.toString(f)) : null;
            case String text -> parse(text);
            case null, default -> null;
        };
    }

    /** Whether the value is a nested object or list. */
    public static boolean isNested(Object value) {
        return value instanceof Map<?, ?> || value instanceof List<?>;
    }

    private static BigDecimal parse(String text) {
        String trimmed = text.strip();
        if (trimmed.isEmpty() || trimmed.length() > 100) {
            return null;
        }
        char first = trimmed.charAt(0);
        if (!(Character.isDigit(first) || first == '-' || first == '+' || first == '.')) {
            return null;
        }
        BigDecimal plain = plainDecimal(trimmed);
        if (plain != null) {
            return plain;
        }
        try {
            BigDecimal decimal = new BigDecimal(trimmed);
            // Exponents far outside any real data would make comparisons and plain text expensive.
            return Math.abs((long) decimal.scale()) > 1000 ? null : decimal;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Longest digit run that always fits a long. */
    private static final int MAX_LONG_DIGITS = 18;

    /**
     * The same value as {@code new BigDecimal(text)} (same unscaled value and scale) for plain decimals
     * such as {@code 42}, {@code -0.50} or {@code .5} of at most 18 digits, without the general parser;
     * {@code null} for anything else (exponents, more digits, other characters), which the general
     * parser then handles. Most profiled and range-checked values take this path.
     */
    static BigDecimal plainDecimal(String text) {
        long[] parsed = new long[2];
        return parsePlain(text, parsed) ? BigDecimal.valueOf(parsed[0], (int) parsed[1]) : null;
    }

    /** {@link #plainDecimal(String)} without allocation: hands the unscaled value and scale to the slot. */
    static boolean plainDecimal(String text, FieldSlot slot) {
        int i = 0;
        boolean negative = false;
        char first = text.charAt(0);
        if (first == '+' || first == '-') {
            negative = first == '-';
            i++;
        }
        long unscaled = 0;
        int digits = 0;
        int scale = 0;
        boolean dot = false;
        for (; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '0' && c <= '9') {
                if (++digits > MAX_LONG_DIGITS) {
                    return false;
                }
                unscaled = unscaled * 10 + (c - '0');
                if (dot) {
                    scale++;
                }
            } else if (c == '.' && !dot) {
                dot = true;
            } else {
                return false;
            }
        }
        if (digits == 0) {
            return false;
        }
        slot.plainValue(negative ? -unscaled : unscaled, scale);
        return true;
    }

    private static boolean parsePlain(String text, long[] parsed) {
        FieldSlot slot = new FieldSlot("");
        if (!plainDecimal(text, slot)) {
            return false;
        }
        parsed[0] = slot.unscaled();
        parsed[1] = slot.scale();
        return true;
    }
}
