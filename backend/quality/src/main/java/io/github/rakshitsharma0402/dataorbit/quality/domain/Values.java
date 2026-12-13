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
        try {
            BigDecimal decimal = new BigDecimal(trimmed);
            // Exponents far outside any real data would make comparisons and plain text expensive.
            return Math.abs((long) decimal.scale()) > 1000 ? null : decimal;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
