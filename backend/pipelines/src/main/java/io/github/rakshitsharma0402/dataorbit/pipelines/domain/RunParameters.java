package io.github.rakshitsharma0402.dataorbit.pipelines.domain;

import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import io.github.rakshitsharma0402.dataorbit.pipelines.domain.PipelineDefinition.Parameter;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The parameter values of one run (specification 06, section 2.2): given values checked against
 * their declared types, defaults for the rest, required ones present. Values stay JSON scalars, so
 * they keep their types until the SQL engine binds them.
 */
public final class RunParameters {

    public static final String REQUIRED = "PARAMETER_REQUIRED";
    public static final String UNKNOWN = "PARAMETER_UNKNOWN";
    public static final String TYPE = "PARAMETER_TYPE";
    public static final String TOO_LONG = "PARAMETER_TOO_LONG";
    /** The longest text value of one parameter. */
    public static final int MAX_TEXT = 1000;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** The resolved values (only parameters with a value) and the problems, one per parameter. */
    public record Resolved(ObjectNode values, List<FieldError> errors) {
        public Resolved {
            errors = List.copyOf(errors);
        }
    }

    private RunParameters() {
    }

    public static Resolved resolve(PipelineDefinition definition, Map<String, ?> given) {
        List<FieldError> errors = new ArrayList<>();
        ObjectNode values = JSON.createObjectNode();
        for (String name : new TreeMap<>(given).keySet()) {
            if (!definition.parameters().containsKey(name)) {
                errors.add(new FieldError(pointer(name), UNKNOWN, "'" + name + "' is not a parameter of the pipeline."));
            }
        }
        for (Map.Entry<String, Parameter> e : new TreeMap<>(definition.parameters()).entrySet()) {
            String name = e.getKey();
            Parameter parameter = e.getValue();
            JsonNode value = given.containsKey(name) ? JSON.valueToTree(given.get(name)) : null;
            if (value == null || value.isNull()) {
                value = parameter.defaultValue();
            }
            if (value == null || value.isNull()) {
                if (parameter.required()) {
                    errors.add(new FieldError(pointer(name), REQUIRED, "A value for '" + name + "' is required."));
                }
                continue;
            }
            if (!value.isValueNode() || !SemanticRules.fits(parameter.type(), value)) {
                errors.add(new FieldError(pointer(name), TYPE,
                        "'" + name + "' must be a value of type " + parameter.type().name().toLowerCase() + "."));
                continue;
            }
            if (value.isString() && value.asString().length() > MAX_TEXT) {
                errors.add(new FieldError(pointer(name), TOO_LONG,
                        "'" + name + "' must have at most " + MAX_TEXT + " characters."));
                continue;
            }
            values.set(name, value);
        }
        return new Resolved(values, errors);
    }

    /**
     * The values a {@code sql} node binds, for every declared parameter ({@code null} without a value):
     * {@code String}, {@code Long}, {@code Double}, {@code Boolean}, {@code LocalDate}, or a
     * {@code LocalDateTime} in UTC for a timestamp. Values are bound by the engine, never put into text.
     *
     * @param values resolved values, as {@link #resolve} returns them
     */
    public static Map<String, Object> bindings(PipelineDefinition definition, JsonNode values) {
        Map<String, Object> bound = new TreeMap<>();
        for (Map.Entry<String, Parameter> e : definition.parameters().entrySet()) {
            JsonNode value = values == null ? null : values.get(e.getKey());
            bound.put(e.getKey(), value == null || value.isNull() ? null : switch (e.getValue().type()) {
                case STRING -> value.asString();
                case INTEGER -> value.decimalValue().longValueExact();
                case NUMBER -> value.doubleValue();
                case BOOLEAN -> value.asBoolean();
                case DATE -> LocalDate.parse(value.asString());
                case TIMESTAMP -> OffsetDateTime.parse(value.asString()).withOffsetSameInstant(ZoneOffset.UTC)
                        .toLocalDateTime();
            });
        }
        return bound;
    }

    private static String pointer(String name) {
        return "/parameters/" + name.replace("~", "~0").replace("/", "~1");
    }
}
