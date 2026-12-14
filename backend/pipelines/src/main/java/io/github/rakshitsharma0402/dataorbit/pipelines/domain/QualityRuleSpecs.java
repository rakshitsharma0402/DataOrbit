package io.github.rakshitsharma0402.dataorbit.pipelines.domain;

import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import io.github.rakshitsharma0402.dataorbit.quality.api.QualityRuleChecks;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleDefinition;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleSeverity;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleType;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * The rules of a {@code quality} node as quality rule definitions. A rule naming several
 * {@code columns} becomes one rule per column, except {@code unique}, which checks one column (a
 * combined key can be checked by a {@code sql} node that builds it). Every rule has severity
 * {@code ERROR}: a failed rule fails the node's report, and a blocking node stops the run.
 */
public final class QualityRuleSpecs {

    /** Code of every problem found here. */
    public static final String INVALID = "QUALITY_RULE_INVALID";

    private QualityRuleSpecs() {
    }

    /** A converted rule and the pointer of the definition rule it came from. */
    public record Converted(RuleDefinition definition, String pointer) {
    }

    /** The node's rules converted, and the problems found; the rules are usable only without problems. */
    public record Result(List<Converted> rules, List<FieldError> errors) {

        public Result {
            rules = List.copyOf(rules);
            errors = List.copyOf(errors);
        }

        public List<RuleDefinition> definitions() {
            return rules.stream().map(Converted::definition).toList();
        }

        /** The columns the rules check. */
        public List<String> columns() {
            return rules.stream().map(r -> r.definition().column()).filter(c -> c != null).distinct().toList();
        }
    }

    public static Result convert(JsonNode rules, String nodePointer) {
        List<Converted> converted = new ArrayList<>();
        List<FieldError> errors = new ArrayList<>();
        int index = 0;
        for (JsonNode rule : rules) {
            String at = nodePointer + "/rules/" + index++;
            RuleType type = switch (rule.path("rule").asString("")) {
                case "notNull" -> RuleType.NOT_NULL;
                case "unique" -> RuleType.UNIQUE;
                case "range" -> RuleType.RANGE;
                case "pattern" -> RuleType.PATTERN;
                case "allowedValues" -> RuleType.ALLOWED_VALUES;
                default -> RuleType.ROW_COUNT;
            };
            List<String> columns = new ArrayList<>();
            if (rule.has("column") && rule.has("columns")) {
                errors.add(new FieldError(at, INVALID, "Give either column or columns, not both."));
                continue;
            }
            if (rule.has("column")) {
                columns.add(rule.get("column").asString());
            }
            for (JsonNode column : rule.path("columns")) {
                columns.add(column.asString());
            }
            if (type == RuleType.ROW_COUNT) {
                if (!columns.isEmpty()) {
                    errors.add(new FieldError(at, INVALID, "A rowCount rule checks no column."));
                    continue;
                }
                columns.add(null);
            } else if (columns.isEmpty()) {
                errors.add(new FieldError(at, INVALID, "The rule needs a column."));
                continue;
            } else if (type == RuleType.UNIQUE && columns.size() > 1) {
                errors.add(new FieldError(at + "/columns", INVALID,
                        "A unique rule checks one column; build a combined key in a sql node to check several."));
                continue;
            }
            BigDecimal min = bound(rule.path("min"), at + "/min", errors);
            BigDecimal max = bound(rule.path("max"), at + "/max", errors);
            String pattern = rule.has("pattern") ? rule.get("pattern").asString() : null;
            List<String> values = null;
            if (rule.has("values")) {
                values = new ArrayList<>();
                for (JsonNode value : rule.get("values")) {
                    values.add(value.isString() ? value.asString() : value.toString());
                }
            }
            for (String column : columns) {
                converted.add(new Converted(new RuleDefinition(type, column, min, max, pattern, values,
                        RuleSeverity.ERROR), at));
            }
        }
        List<FieldError> problems = QualityRuleChecks.problems(converted.stream().map(Converted::definition).toList());
        for (FieldError problem : problems) {
            String field = problem.field();
            String pointer = nodePointer + "/rules";
            if (field.startsWith("/rules/")) {
                String rest = field.substring("/rules/".length());
                int slash = rest.indexOf('/');
                int i = Integer.parseInt(slash < 0 ? rest : rest.substring(0, slash));
                pointer = converted.get(i).pointer() + (slash < 0 ? "" : rest.substring(slash));
            }
            FieldError error = new FieldError(pointer, INVALID, problem.message());
            if (!errors.contains(error)) {
                errors.add(error);
            }
        }
        return new Result(converted, errors);
    }

    private static BigDecimal bound(JsonNode value, String at, List<FieldError> errors) {
        if (value.isMissingNode() || value.isNull()) {
            return null;
        }
        if (value.isNumber()) {
            return value.decimalValue();
        }
        try {
            return new BigDecimal(value.asString().trim());
        } catch (NumberFormatException e) {
            errors.add(new FieldError(at, INVALID, "A bound is a number."));
            return null;
        }
    }
}
