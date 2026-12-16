package io.github.rakshitsharma0402.dataorbit.formats.domain;

import io.github.rakshitsharma0402.dataorbit.formats.api.FieldType;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaDescriptor;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaField;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Builds a schema while records stream past: one entry per field, so memory depends on the number of
 * fields, never on the number of records. Each field keeps the narrowest type that fits every
 * non-null value seen ({@link #widen}).
 */
public final class SchemaBuilder {

    private static final int LONGEST_TYPED_TEXT = 40;
    /** Length of {@code yyyy-mm-dd}. */
    private static final int DATE_LENGTH = 10;
    private static final Pattern TIMESTAMP = Pattern.compile(
            "\\d{4}-(0[1-9]|1[0-2])-(0[1-9]|[12]\\d|3[01])[T ]([01]\\d|2[0-3]):[0-5]\\d(:[0-5]\\d(\\.\\d{1,9})?)?"
                    + "(Z|[+-]([01]\\d|2[0-3]):?[0-5]\\d)?");

    private final List<String> names = new ArrayList<>();
    private final Map<String, Integer> positions = new HashMap<>();
    private final List<FieldType> types = new ArrayList<>();
    private final List<Boolean> nullable = new ArrayList<>();
    private long records;

    /**
     * Declares a field in order (a CSV header name); a field seen again keeps its first position.
     *
     * @return the field's position, for {@link #textValueAt}
     */
    public int field(String name) {
        return position(name);
    }

    /** Records a value of a field; {@code UNKNOWN} stands for null or empty. */
    public void value(String name, FieldType type) {
        int i = position(name);
        if (type == FieldType.UNKNOWN) {
            nullable.set(i, true);
        } else {
            types.set(i, widen(types.get(i), type));
        }
    }

    /**
     * Records a text value of a field (a CSV field). Same as {@code value(name, typeOfText(text))}, but
     * skips typing a non-empty value of a field that is already {@code STRING}, since nothing can widen
     * it further.
     */
    public void textValue(String name, String text) {
        int i = position(name);
        if (text.isEmpty()) {
            nullable.set(i, true);
        } else if (types.get(i) != FieldType.STRING) {
            types.set(i, widen(types.get(i), typeOfText(text)));
        }
    }

    /** {@link #textValue} for the field at {@code position}, as {@link #field} returned it. */
    public void textValueAt(int position, String text) {
        if (text.isEmpty()) {
            nullable.set(position, true);
        } else if (types.get(position) != FieldType.STRING) {
            types.set(position, widen(types.get(position), typeOfText(text)));
        }
    }

    /** Marks the end of a record that had a value for every field declared so far (a CSV record). */
    public void endFullRecord() {
        records++;
    }

    /** Marks the end of one record; fields not seen in it become nullable (JSON). */
    public void endRecord(java.util.Set<String> seen) {
        records++;
        for (int i = 0; i < names.size(); i++) {
            if (!seen.contains(names.get(i))) {
                nullable.set(i, true);
            }
        }
    }

    /** Whether a field of this name was declared or seen. */
    public boolean has(String name) {
        return positions.containsKey(name);
    }

    /** The number of records ended so far. */
    public long records() {
        return records;
    }

    /** The number of fields declared or seen so far. */
    public int fieldCount() {
        return names.size();
    }

    /** The schema so far. */
    public SchemaDescriptor build() {
        List<SchemaField> fields = new ArrayList<>(names.size());
        for (int i = 0; i < names.size(); i++) {
            fields.add(new SchemaField(names.get(i), types.get(i), nullable.get(i)));
        }
        return new SchemaDescriptor(fields);
    }

    private int position(String name) {
        Integer i = positions.get(name);
        if (i != null) {
            return i;
        }
        int added = names.size();
        names.add(name);
        positions.put(name, added);
        types.add(FieldType.UNKNOWN);
        // A field that first appears after some records was missing from them.
        nullable.add(records > 0);
        return added;
    }

    /** The type of a text value (a CSV field); empty text is {@code UNKNOWN}, meaning null. */
    public static FieldType typeOfText(String text) {
        if (text.isEmpty()) {
            return FieldType.UNKNOWN;
        }
        if (text.length() > LONGEST_TYPED_TEXT) {
            return FieldType.STRING;
        }
        if (text.equalsIgnoreCase("true") || text.equalsIgnoreCase("false")) {
            return FieldType.BOOLEAN;
        }
        if (isInteger(text)) {
            return FieldType.INTEGER;
        }
        if (isNumber(text)) {
            return FieldType.NUMBER;
        }
        if (text.length() == DATE_LENGTH && isDatePrefix(text)) {
            return FieldType.DATE;
        }
        if (text.length() > DATE_LENGTH && isDatePrefix(text) && TIMESTAMP.matcher(text).matches()) {
            return FieldType.TIMESTAMP;
        }
        return FieldType.STRING;
    }

    // Hand-written scanners for the hot path of schema detection (a regular expression per value was
    // most of the validation time of a large CSV). Digits are ASCII 0-9, as \\d in a Java pattern.

    /** {@code [+-]?\\d+} */
    static boolean isInteger(String text) {
        int i = sign(text);
        int digits = digits(text, i);
        return digits > 0 && i + digits == text.length();
    }

    /** {@code [+-]?(\\d+\\.\\d*|\\.\\d+|\\d+)([eE][+-]?\\d+)?} */
    static boolean isNumber(String text) {
        int i = sign(text);
        int before = digits(text, i);
        i += before;
        if (i < text.length() && text.charAt(i) == '.') {
            i++;
            int after = digits(text, i);
            if (before == 0 && after == 0) {
                return false;
            }
            i += after;
        } else if (before == 0) {
            return false;
        }
        if (i < text.length() && (text.charAt(i) == 'e' || text.charAt(i) == 'E')) {
            i++;
            i += sign(text, i);
            int exponent = digits(text, i);
            if (exponent == 0) {
                return false;
            }
            i += exponent;
        }
        return i == text.length();
    }

    /** Whether the text starts with {@code \\d{4}-(0[1-9]|1[0-2])-(0[1-9]|[12]\\d|3[01])}. */
    static boolean isDatePrefix(String text) {
        if (text.length() < DATE_LENGTH || digits(text, 0) < 4 || text.charAt(4) != '-' || text.charAt(7) != '-') {
            return false;
        }
        char m1 = text.charAt(5);
        char m2 = text.charAt(6);
        char d1 = text.charAt(8);
        char d2 = text.charAt(9);
        boolean month = (m1 == '0' && m2 >= '1' && m2 <= '9') || (m1 == '1' && m2 >= '0' && m2 <= '2');
        boolean day = (d1 == '0' && d2 >= '1' && d2 <= '9') || ((d1 == '1' || d1 == '2') && isDigit(d2))
                || (d1 == '3' && (d2 == '0' || d2 == '1'));
        return month && day;
    }

    private static int sign(String text) {
        return sign(text, 0);
    }

    private static int sign(String text, int at) {
        return at < text.length() && (text.charAt(at) == '+' || text.charAt(at) == '-') ? 1 : 0;
    }

    private static int digits(String text, int from) {
        int i = from;
        while (i < text.length() && isDigit(text.charAt(i))) {
            i++;
        }
        return i - from;
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    /** The narrowest type that fits values of both types. */
    public static FieldType widen(FieldType a, FieldType b) {
        if (a == b || b == FieldType.UNKNOWN) {
            return a;
        }
        if (a == FieldType.UNKNOWN) {
            return b;
        }
        if (isOneOf(a, b, FieldType.INTEGER, FieldType.NUMBER)) {
            return FieldType.NUMBER;
        }
        if (isOneOf(a, b, FieldType.DATE, FieldType.TIMESTAMP)) {
            return FieldType.TIMESTAMP;
        }
        return FieldType.STRING;
    }

    private static boolean isOneOf(FieldType a, FieldType b, FieldType x, FieldType y) {
        return (a == x && b == y) || (a == y && b == x);
    }
}
