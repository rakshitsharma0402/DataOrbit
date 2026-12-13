package io.github.rakshitsharma0402.dataorbit.pipelines.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * The canonical form of a schema-valid definition (specification 06, section 1, step 5): object keys
 * sorted, schema defaults applied ({@code version: latest}, {@code createIfMissing: true},
 * {@code blocking: true}, {@code timeZone: UTC} of a cron schedule). Execution always uses this form,
 * never the original text, and its SHA-256 identifies the definition.
 */
public final class Canonical {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private Canonical() {
    }

    public static JsonNode of(JsonNode definition) {
        ObjectNode copy = (ObjectNode) definition.deepCopy();
        for (JsonNode input : copy.path("inputs")) {
            if (!input.has("version")) {
                ((ObjectNode) input).put("version", "latest");
            }
        }
        for (JsonNode output : copy.path("outputs")) {
            if (!output.has("createIfMissing")) {
                ((ObjectNode) output).put("createIfMissing", true);
            }
        }
        for (JsonNode node : copy.path("nodes")) {
            if ("quality".equals(node.path("type").asString("")) && !node.has("blocking")) {
                ((ObjectNode) node).put("blocking", true);
            }
        }
        for (JsonNode schedule : copy.path("schedules")) {
            if (schedule.has("cron") && !schedule.has("timeZone")) {
                ((ObjectNode) schedule).put("timeZone", "UTC");
            }
        }
        return sorted(copy);
    }

    /** Compact JSON text of the canonical form. */
    public static String text(JsonNode canonical) {
        return JSON.writeValueAsString(canonical);
    }

    public static String sha256(JsonNode canonical) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text(canonical).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static JsonNode sorted(JsonNode node) {
        if (node.isObject()) {
            List<String> names = new ArrayList<>();
            for (Map.Entry<String, JsonNode> entry : node.properties()) {
                names.add(entry.getKey());
            }
            names.sort(null);
            ObjectNode out = NODES.objectNode();
            for (String name : names) {
                out.set(name, sorted(node.get(name)));
            }
            return out;
        }
        if (node.isArray()) {
            ArrayNode out = NODES.arrayNode();
            for (JsonNode item : node) {
                out.add(sorted(item));
            }
            return out;
        }
        return node;
    }
}
