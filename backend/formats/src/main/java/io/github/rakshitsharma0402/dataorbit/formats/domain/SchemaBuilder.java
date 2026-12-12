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
    private static final Pattern INTEGER = Pattern.compile("[+-]?\\d+");
    private static final Pattern NUMBER = Pattern.compile("[+-]?(\\d+\\.\\d*|\\.\\d+|\\d+)([eE][+-]?\\d+)?");
    private static final Pattern DATE = Pattern.compile("\\d{4}-(0[1-9]|1[0-2])-(0[1-9]|[12]\\d|3[01])");
    private static final Pattern TIMESTAMP = Pattern.compile(
            "\\d{4}-(0[1-9]|1[0-2])-(0[1-9]|[12]\\d|3[01])[T ]([01]\\d|2[0-3]):[0-5]\\d(:[0-5]\\d(\\.\\d{1,9})?)?"
                    + "(Z|[+-]([01]\\d|2[0-3]):?[0-5]\\d)?");

    private final List<String> names = new ArrayList<>();
    private final Map<String, Integer> positions = new HashMap<>();
    private final List<FieldType> types = new ArrayList<>();
    private final List<Boolean> nullable = new ArrayList<>();
    private long records;

    /** Declares a field in order (a CSV header name); a field seen again keeps its first position. */
    public void field(String name) {
        position(name);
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
        if (INTEGER.matcher(text).matches()) {
            return FieldType.INTEGER;
        }
        if (NUMBER.matcher(text).matches()) {
            return FieldType.NUMBER;
        }
        if (DATE.matcher(text).matches()) {
            return FieldType.DATE;
        }
        if (TIMESTAMP.matcher(text).matches()) {
            return FieldType.TIMESTAMP;
        }
        return FieldType.STRING;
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
