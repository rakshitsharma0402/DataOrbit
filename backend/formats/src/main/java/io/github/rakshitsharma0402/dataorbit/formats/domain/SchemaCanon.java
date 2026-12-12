package io.github.rakshitsharma0402.dataorbit.formats.domain;

import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaChange;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaDescriptor;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaField;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The canonical form of a schema and comparison of two schemas. The canonical JSON lists the fields
 * in order as {@code {"fields":[{"name":…,"type":…,"nullable":…},…]}} with no spaces, names escaped
 * as JSON strings; its SHA-256 is the fingerprint, so equal schemas share one row.
 */
public final class SchemaCanon {

    private SchemaCanon() {
    }

    /** The canonical JSON text. */
    public static String canonicalJson(SchemaDescriptor schema) {
        StringBuilder json = new StringBuilder("{\"fields\":[");
        for (int i = 0; i < schema.fields().size(); i++) {
            SchemaField field = schema.fields().get(i);
            if (i > 0) {
                json.append(',');
            }
            json.append("{\"name\":");
            string(json, field.name());
            json.append(",\"type\":\"").append(field.type().name()).append("\",\"nullable\":")
                    .append(field.nullable()).append('}');
        }
        return json.append("]}").toString();
    }

    /** The SHA-256 of the canonical JSON, in lowercase hexadecimal. */
    public static String fingerprint(SchemaDescriptor schema) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonicalJson(schema).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    /** The difference from one schema to another, by field name. */
    public static SchemaChange.Summary compare(SchemaDescriptor from, SchemaDescriptor to) {
        Map<String, SchemaField> before = byName(from);
        Map<String, SchemaField> after = byName(to);
        List<SchemaField> added = new ArrayList<>();
        List<SchemaField> removed = new ArrayList<>();
        List<SchemaChange.Retyped> retyped = new ArrayList<>();
        List<SchemaChange.NullabilityChanged> nullability = new ArrayList<>();
        for (SchemaField field : to.fields()) {
            SchemaField old = before.get(field.name());
            if (old == null) {
                added.add(field);
                continue;
            }
            if (old.type() != field.type()) {
                retyped.add(new SchemaChange.Retyped(field.name(), old.type(), field.type()));
            }
            if (old.nullable() != field.nullable()) {
                nullability.add(new SchemaChange.NullabilityChanged(field.name(), old.nullable(), field.nullable()));
            }
        }
        for (SchemaField field : from.fields()) {
            if (!after.containsKey(field.name())) {
                removed.add(field);
            }
        }
        return new SchemaChange.Summary(added, removed, retyped, nullability);
    }

    private static Map<String, SchemaField> byName(SchemaDescriptor schema) {
        Map<String, SchemaField> map = new LinkedHashMap<>();
        for (SchemaField field : schema.fields()) {
            map.putIfAbsent(field.name(), field);
        }
        return map;
    }

    private static void string(StringBuilder json, String value) {
        json.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> json.append("\\\"");
                case '\\' -> json.append("\\\\");
                default -> {
                    if (c < 0x20) {
                        json.append(String.format("\\u%04x", (int) c));
                    } else {
                        json.append(c);
                    }
                }
            }
        }
        json.append('"');
    }
}
