package io.github.rakshitsharma0402.dataorbit.pipelines.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import tools.jackson.databind.JsonNode;

/**
 * A pipeline definition read from its canonical form (specification 06, section 2). Built only from a
 * value that passed the schema, so required fields are present and have their declared types.
 */
public record PipelineDefinition(String name, String description, Map<String, Parameter> parameters,
        Map<String, Input> inputs, Map<String, Output> outputs, Retries defaultRetries, Duration defaultTimeout,
        List<Schedule> schedules, List<Node> nodes) {

    public PipelineDefinition {
        Objects.requireNonNull(name, "name");
        parameters = Map.copyOf(parameters);
        inputs = Map.copyOf(inputs);
        outputs = Map.copyOf(outputs);
        schedules = List.copyOf(schedules);
        nodes = List.copyOf(nodes);
    }

    /** Parameter types of specification 06, section 2.2. */
    public enum ParameterType { STRING, INTEGER, NUMBER, BOOLEAN, DATE, TIMESTAMP }

    /** A typed run parameter; {@code defaultValue} is a JSON scalar or {@code null}. */
    public record Parameter(ParameterType type, JsonNode defaultValue, boolean required) {
    }

    /** A catalog asset read by alias; {@code version} is {@code null} for {@code latest}. */
    public record Input(String asset, Integer version) {
    }

    /** A catalog asset written by alias. */
    public record Output(String asset, String format, boolean createIfMissing) {
    }

    /** Node retries inside one run attempt. */
    public record Retries(int maxAttempts, Duration backoff) {

        public static final Retries NONE = new Retries(1, Duration.ZERO);
    }

    /** A schedule: {@code cron} with a time zone, or a single {@code at} instant. */
    public record Schedule(String cron, String timeZone, Instant at, Map<String, JsonNode> parameters) {

        public Schedule {
            parameters = Map.copyOf(parameters);
        }
    }

    /** Node types of specification 06, section 2.1. */
    public enum NodeType { SQL, TRANSFORM, QUALITY, WRITE }

    /**
     * One node. Type-specific fields are {@code null} for other types: {@code query} (sql),
     * {@code operation} (transform), {@code rules} and {@code blocking} (quality), {@code output} (write).
     */
    public record Node(int index, String id, NodeType type, List<String> inputs, List<String> dependsOn,
            Retries retries, Duration timeout, String query, JsonNode operation, JsonNode rules, boolean blocking,
            String output) {

        public Node {
            inputs = List.copyOf(inputs);
            dependsOn = List.copyOf(dependsOn);
        }

        /** The JSON Pointer of this node in the definition. */
        public String pointer() {
            return "/nodes/" + index;
        }
    }

    /** Reads a schema-valid canonical definition. */
    public static PipelineDefinition read(JsonNode canonical) {
        Map<String, Parameter> parameters = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> e : canonical.path("parameters").properties()) {
            JsonNode p = e.getValue();
            parameters.put(e.getKey(), new Parameter(ParameterType.valueOf(p.get("type").asString().toUpperCase()),
                    p.has("default") ? p.get("default") : null, p.path("required").asBoolean(false)));
        }
        Map<String, Input> inputs = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> e : canonical.path("inputs").properties()) {
            JsonNode version = e.getValue().path("version");
            inputs.put(e.getKey(), new Input(e.getValue().get("asset").asString(),
                    version.isIntegralNumber() ? version.asInt() : null));
        }
        Map<String, Output> outputs = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> e : canonical.path("outputs").properties()) {
            JsonNode o = e.getValue();
            outputs.put(e.getKey(), new Output(o.get("asset").asString(), o.get("format").asString(),
                    o.path("createIfMissing").asBoolean(true)));
        }
        JsonNode defaults = canonical.path("defaults");
        Retries defaultRetries = defaults.has("retries") ? retries(defaults.get("retries")) : Retries.NONE;
        Duration defaultTimeout = defaults.has("timeout") ? Duration.parse(defaults.get("timeout").asString()) : null;
        List<Schedule> schedules = new ArrayList<>();
        for (JsonNode s : canonical.path("schedules")) {
            Map<String, JsonNode> values = new LinkedHashMap<>();
            for (Map.Entry<String, JsonNode> e : s.path("parameters").properties()) {
                values.put(e.getKey(), e.getValue());
            }
            schedules.add(new Schedule(s.has("cron") ? s.get("cron").asString() : null,
                    s.has("cron") ? s.path("timeZone").asString("UTC") : null,
                    s.has("at") ? java.time.OffsetDateTime.parse(s.get("at").asString()).toInstant() : null, values));
        }
        List<Node> nodes = new ArrayList<>();
        int index = 0;
        for (JsonNode n : canonical.path("nodes")) {
            NodeType type = NodeType.valueOf(n.get("type").asString().toUpperCase());
            nodes.add(new Node(index++, n.get("id").asString(), type, strings(n.path("inputs")),
                    strings(n.path("dependsOn")), n.has("retries") ? retries(n.get("retries")) : defaultRetries,
                    n.has("timeout") ? Duration.parse(n.get("timeout").asString()) : defaultTimeout,
                    type == NodeType.SQL ? n.get("query").asString() : null,
                    type == NodeType.TRANSFORM ? n.get("operation") : null,
                    type == NodeType.QUALITY ? n.get("rules") : null,
                    type != NodeType.QUALITY || n.path("blocking").asBoolean(true),
                    type == NodeType.WRITE ? n.get("output").asString() : null));
        }
        return new PipelineDefinition(canonical.get("name").asString(),
                canonical.has("description") ? canonical.get("description").asString() : null, parameters, inputs,
                outputs, defaultRetries, defaultTimeout, schedules, nodes);
    }

    private static Retries retries(JsonNode node) {
        return new Retries(node.get("maxAttempts").asInt(),
                node.has("backoff") ? Duration.parse(node.get("backoff").asString()) : Duration.ZERO);
    }

    private static List<String> strings(JsonNode array) {
        List<String> values = new ArrayList<>();
        for (JsonNode item : array) {
            values.add(item.asString());
        }
        return values;
    }
}
