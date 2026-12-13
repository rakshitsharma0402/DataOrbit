package io.github.rakshitsharma0402.dataorbit.pipelines.domain;

import io.github.rakshitsharma0402.dataorbit.processing.api.NativeOperation;
import io.github.rakshitsharma0402.dataorbit.processing.api.NativeOperation.CastType;
import io.github.rakshitsharma0402.dataorbit.processing.api.NativeOperation.Comparison;
import io.github.rakshitsharma0402.dataorbit.processing.api.NativeOperation.Condition;
import io.github.rakshitsharma0402.dataorbit.processing.api.NativeOperation.SortKey;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/**
 * Turns the {@code operation} of a validated {@code transform} node (specification 06, section 2.1)
 * into the engine's {@link NativeOperation}. The schema has already checked the shape.
 */
public final class Operations {

    private Operations() {
    }

    public static NativeOperation of(JsonNode operation) {
        if (operation.has("select")) {
            return new NativeOperation.Select(strings(operation.get("select")));
        }
        if (operation.has("rename")) {
            Map<String, String> names = new LinkedHashMap<>();
            for (Map.Entry<String, JsonNode> e : operation.get("rename").properties()) {
                names.put(e.getKey(), e.getValue().asString());
            }
            return new NativeOperation.Rename(names);
        }
        if (operation.has("filter")) {
            List<Condition> conditions = new ArrayList<>();
            for (JsonNode c : operation.get("filter")) {
                conditions.add(new Condition(c.get("column").asString(), comparison(c.get("op").asString()),
                        c.has("value") ? value(c.get("value")) : null));
            }
            return new NativeOperation.Filter(conditions);
        }
        if (operation.has("cast")) {
            Map<String, CastType> types = new LinkedHashMap<>();
            for (Map.Entry<String, JsonNode> e : operation.get("cast").properties()) {
                types.put(e.getKey(), CastType.valueOf(e.getValue().asString().toUpperCase(Locale.ROOT)));
            }
            return new NativeOperation.Cast(types);
        }
        if (operation.has("deduplicate")) {
            return new NativeOperation.Deduplicate(strings(operation.get("deduplicate").path("keys")));
        }
        if (operation.has("sort")) {
            List<SortKey> keys = new ArrayList<>();
            for (JsonNode key : operation.get("sort")) {
                keys.add(new SortKey(key.get("column").asString(), "desc".equals(key.path("direction").asString("asc"))));
            }
            return new NativeOperation.Sort(keys);
        }
        if (operation.has("union")) {
            return new NativeOperation.Union(operation.get("union").path("byName").asBoolean(false));
        }
        throw new IllegalArgumentException("unknown operation");
    }

    private static Comparison comparison(String op) {
        return switch (op) {
            case "eq" -> Comparison.EQ;
            case "ne" -> Comparison.NE;
            case "lt" -> Comparison.LT;
            case "le" -> Comparison.LE;
            case "gt" -> Comparison.GT;
            case "ge" -> Comparison.GE;
            case "in" -> Comparison.IN;
            case "notIn" -> Comparison.NOT_IN;
            case "isNull" -> Comparison.IS_NULL;
            case "notNull" -> Comparison.NOT_NULL;
            default -> throw new IllegalArgumentException("unknown comparison");
        };
    }

    /** A JSON value as a Java value: text, a whole number as long, a decimal, a boolean, a list, or null. */
    public static Object value(JsonNode value) {
        if (value == null || value.isNull() || value.isMissingNode()) {
            return null;
        }
        if (value.isArray()) {
            List<Object> list = new ArrayList<>();
            for (JsonNode item : value) {
                list.add(value(item));
            }
            return list;
        }
        if (value.isBoolean()) {
            return value.asBoolean();
        }
        if (value.isIntegralNumber() && value.canConvertToLong()) {
            return value.asLong();
        }
        if (value.isNumber()) {
            return value.decimalValue();
        }
        if (value.isString()) {
            return value.asString();
        }
        // Objects are not filter values; the engine refuses them with a safe message.
        return value.toString();
    }

    private static List<String> strings(JsonNode array) {
        List<String> values = new ArrayList<>();
        for (JsonNode item : array) {
            values.add(item.asString());
        }
        return values;
    }
}
