package io.github.rakshitsharma0402.dataorbit.pipelines.domain;

import io.github.rakshitsharma0402.dataorbit.execution.api.CronSchedule;
import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import io.github.rakshitsharma0402.dataorbit.pipelines.domain.PipelineDefinition.Node;
import io.github.rakshitsharma0402.dataorbit.pipelines.domain.PipelineDefinition.NodeType;
import io.github.rakshitsharma0402.dataorbit.pipelines.domain.PipelineDefinition.Parameter;
import io.github.rakshitsharma0402.dataorbit.processing.api.SqlInspection;
import io.github.rakshitsharma0402.dataorbit.processing.api.SqlInspector;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * The rules of specification 06, section 4 that a JSON Schema cannot express, checked on a definition
 * that passed the schema. Each problem carries its stable code and the JSON Pointer of what to fix.
 * The run-time rules ({@code UNKNOWN_ASSET}, {@code COLUMN_UNKNOWN}) are checked when a run is planned.
 */
public final class SemanticRules {

    public static final String DUPLICATE_NODE_ID = "DUPLICATE_NODE_ID";
    public static final String UNKNOWN_REFERENCE = "UNKNOWN_REFERENCE";
    public static final String GRAPH_CYCLE = "GRAPH_CYCLE";
    public static final String UNKNOWN_OUTPUT = "UNKNOWN_OUTPUT";
    public static final String OUTPUT_NOT_WRITTEN_ONCE = "OUTPUT_NOT_WRITTEN_ONCE";
    public static final String INPUT_COUNT = "INPUT_COUNT";
    public static final String SQL_NOT_SINGLE_SELECT = "SQL_NOT_SINGLE_SELECT";
    public static final String SQL_EXTERNAL_ACCESS = "SQL_EXTERNAL_ACCESS";
    public static final String UNDECLARED_PARAMETER = "UNDECLARED_PARAMETER";
    public static final String PARAMETER_DEFAULT_INVALID = "PARAMETER_DEFAULT_INVALID";
    public static final String SCHEDULE_INVALID = "SCHEDULE_INVALID";

    private final SqlInspector sql;

    public SemanticRules(SqlInspector sql) {
        this.sql = Objects.requireNonNull(sql, "sql");
    }

    public List<FieldError> check(PipelineDefinition definition) {
        List<FieldError> errors = new ArrayList<>();
        Set<String> inputs = definition.inputs().keySet();
        Map<String, Node> nodes = new HashMap<>();
        for (Node node : definition.nodes()) {
            if (inputs.contains(node.id())) {
                errors.add(new FieldError(node.pointer() + "/id", DUPLICATE_NODE_ID,
                        "'" + node.id() + "' is already the alias of an input."));
            } else if (nodes.putIfAbsent(node.id(), node) != null) {
                errors.add(new FieldError(node.pointer() + "/id", DUPLICATE_NODE_ID,
                        "Another node already has the ID '" + node.id() + "'."));
            }
        }
        for (Node node : definition.nodes()) {
            for (String input : node.inputs()) {
                if (!inputs.contains(input) && !nodes.containsKey(input)) {
                    errors.add(new FieldError(node.pointer() + "/inputs", UNKNOWN_REFERENCE,
                            "'" + input + "' is neither an input nor a node."));
                }
            }
            for (String dependency : node.dependsOn()) {
                if (!nodes.containsKey(dependency)) {
                    errors.add(new FieldError(node.pointer() + "/dependsOn", UNKNOWN_REFERENCE,
                            "'" + dependency + "' is not a node."));
                }
            }
            if (node.type() == NodeType.TRANSFORM) {
                boolean union = node.operation().has("union");
                if (union ? node.inputs().size() < 2 : node.inputs().size() != 1) {
                    errors.add(new FieldError(node.pointer() + "/inputs", INPUT_COUNT, union
                            ? "A union takes two or more inputs." : "This operation takes exactly one input."));
                }
            }
            if (node.type() == NodeType.WRITE && !definition.outputs().containsKey(node.output())) {
                errors.add(new FieldError(node.pointer() + "/output", UNKNOWN_OUTPUT,
                        "'" + node.output() + "' is not a declared output."));
            }
            if (node.type() == NodeType.SQL) {
                checkSql(node, definition, errors);
            }
            if (node.type() == NodeType.QUALITY) {
                errors.addAll(QualityRuleSpecs.convert(node.rules(), node.pointer()).errors());
            }
        }
        List<String> blocked = PipelineGraph.blocked(definition);
        if (!blocked.isEmpty()) {
            errors.add(new FieldError("/nodes", GRAPH_CYCLE,
                    "the dependency graph has a cycle among " + String.join(", ", blocked)));
        }
        for (String output : definition.outputs().keySet()) {
            long writers = definition.nodes().stream()
                    .filter(n -> n.type() == NodeType.WRITE && output.equals(n.output())).count();
            if (writers != 1) {
                errors.add(new FieldError("/outputs/" + output, OUTPUT_NOT_WRITTEN_ONCE,
                        "must be written by exactly one write node (found " + writers + ")"));
            }
        }
        for (Map.Entry<String, Parameter> entry : definition.parameters().entrySet()) {
            JsonNode value = entry.getValue().defaultValue();
            if (value != null && !fits(entry.getValue().type(), value)) {
                errors.add(new FieldError("/parameters/" + entry.getKey() + "/default", PARAMETER_DEFAULT_INVALID,
                        "The default does not have the parameter's type."));
            }
        }
        for (int i = 0; i < definition.schedules().size(); i++) {
            errors.addAll(scheduleProblems(definition, i));
        }
        return errors;
    }

    /**
     * A schedule's cron expression and time zone must parse, and its parameter values must be a valid
     * set of run parameters (required ones present, declared names, declared types).
     */
    private static List<FieldError> scheduleProblems(PipelineDefinition definition, int index) {
        List<FieldError> errors = new ArrayList<>();
        PipelineDefinition.Schedule schedule = definition.schedules().get(index);
        String at = "/schedules/" + index;
        if (schedule.cron() != null) {
            try {
                java.time.ZoneId.of(schedule.timeZone());
                try {
                    CronSchedule.parse(schedule.cron(), schedule.timeZone());
                } catch (IllegalArgumentException e) {
                    errors.add(new FieldError(at + "/cron", SCHEDULE_INVALID, e.getMessage()));
                }
            } catch (java.time.DateTimeException e) {
                errors.add(new FieldError(at + "/timeZone", SCHEDULE_INVALID, "This is not a known time zone."));
            }
        }
        for (FieldError error : RunParameters.resolve(definition, schedule.parameters()).errors()) {
            errors.add(new FieldError(at + error.field(), error.code(), error.message()));
        }
        return errors;
    }

    private void checkSql(Node node, PipelineDefinition definition, List<FieldError> errors) {
        String at = node.pointer() + "/query";
        SqlInspection inspection = sql.inspect(node.query());
        if (!inspection.singleSelect()) {
            errors.add(new FieldError(at, SQL_NOT_SINGLE_SELECT, inspection.parseError() != null
                    ? "The query must be one SELECT statement: " + inspection.parseError()
                    : "The query must be exactly one SELECT statement."));
            return;
        }
        for (String function : inspection.tableFunctions()) {
            errors.add(new FieldError(at, SQL_EXTERNAL_ACCESS,
                    "'" + function + "' is not allowed (no file, network or catalog access)"));
        }
        for (String function : inspection.refusedFunctions()) {
            errors.add(new FieldError(at, SQL_EXTERNAL_ACCESS,
                    "'" + function + "' is not allowed: a query reads only its input tables."));
        }
        for (String table : inspection.qualifiedTables()) {
            errors.add(new FieldError(at, SQL_EXTERNAL_ACCESS,
                    "'" + table + "' is not allowed: a query reads only its input tables."));
        }
        Set<String> readable = new HashSet<>();
        for (String input : node.inputs()) {
            readable.add(input.toLowerCase(Locale.ROOT));
        }
        for (String table : inspection.tables()) {
            if (!readable.contains(table)) {
                errors.add(new FieldError(at, SQL_EXTERNAL_ACCESS,
                        "'" + table + "' is not one of the node's inputs; a query reads only its input tables."));
            }
        }
        for (String parameter : inspection.parameters()) {
            if (!definition.parameters().containsKey(parameter)) {
                errors.add(new FieldError(at, UNDECLARED_PARAMETER,
                        "'$" + parameter + "' is not a declared parameter."));
            }
        }
    }

    /** Whether a JSON scalar is a value of a parameter type. */
    public static boolean fits(PipelineDefinition.ParameterType type, JsonNode value) {
        return switch (type) {
            case STRING -> value.isString();
            case INTEGER -> value.isIntegralNumber()
                    || (value.isNumber() && value.decimalValue().stripTrailingZeros().scale() <= 0);
            case NUMBER -> value.isNumber();
            case BOOLEAN -> value.isBoolean();
            case DATE -> value.isString() && parses(() -> LocalDate.parse(value.asString()));
            case TIMESTAMP -> value.isString() && parses(() -> OffsetDateTime.parse(value.asString()));
        };
    }

    private static boolean parses(Runnable parse) {
        try {
            parse.run();
            return true;
        } catch (DateTimeParseException e) {
            return false;
        }
    }
}
