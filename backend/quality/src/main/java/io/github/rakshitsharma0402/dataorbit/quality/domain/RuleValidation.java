package io.github.rakshitsharma0402.dataorbit.quality.domain;

import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleDefinition;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleType;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Checks rule definitions before a rule set is recorded; one field error per problem. */
public final class RuleValidation {

    public static final int MAX_RULES = 50;
    public static final int MAX_UNIQUE_RULES = 3;
    public static final int MAX_COLUMN_LENGTH = 1000;
    public static final int MAX_PATTERN_LENGTH = 1000;
    public static final int MAX_ALLOWED_VALUES = 500;
    public static final int MAX_ALLOWED_VALUE_LENGTH = 500;

    private RuleValidation() {
    }

    /** The problems of a list of rules; empty when it can be recorded. */
    public static List<FieldError> problems(List<RuleDefinition> rules) {
        List<FieldError> errors = new ArrayList<>();
        if (rules.size() > MAX_RULES) {
            errors.add(new FieldError("/rules", "TOO_MANY", "A rule set holds at most " + MAX_RULES + " rules."));
            return errors;
        }
        long unique = rules.stream().filter(r -> r != null && r.type() == RuleType.UNIQUE).count();
        if (unique > MAX_UNIQUE_RULES) {
            errors.add(new FieldError("/rules", "TOO_MANY_UNIQUE",
                    "A rule set holds at most " + MAX_UNIQUE_RULES + " UNIQUE rules."));
        }
        for (int i = 0; i < rules.size(); i++) {
            check(rules.get(i), "/rules/" + i, errors);
        }
        return errors;
    }

    private static void check(RuleDefinition rule, String at, List<FieldError> errors) {
        if (rule == null) {
            errors.add(new FieldError(at, "REQUIRED", "A rule is required."));
            return;
        }
        RuleType type = rule.type();
        if (type == RuleType.ROW_COUNT) {
            if (rule.column() != null) {
                errors.add(new FieldError(at + "/column", "NOT_ALLOWED", "A ROW_COUNT rule checks no column."));
            }
        } else if (rule.column() == null || rule.column().isEmpty()) {
            errors.add(new FieldError(at + "/column", "REQUIRED", "The rule needs a column."));
        } else if (rule.column().codePointCount(0, rule.column().length()) > MAX_COLUMN_LENGTH) {
            errors.add(new FieldError(at + "/column", "TOO_LONG",
                    "A column name has at most " + MAX_COLUMN_LENGTH + " characters."));
        }
        boolean bounds = type == RuleType.RANGE || type == RuleType.ROW_COUNT;
        notAllowed(!bounds && rule.min() != null, at + "/min", errors);
        notAllowed(!bounds && rule.max() != null, at + "/max", errors);
        notAllowed(type != RuleType.PATTERN && rule.pattern() != null, at + "/pattern", errors);
        notAllowed(type != RuleType.ALLOWED_VALUES && rule.values() != null, at + "/values", errors);
        switch (type) {
            case RANGE, ROW_COUNT -> checkBounds(rule, type, at, errors);
            case PATTERN -> checkPattern(rule.pattern(), at + "/pattern", errors);
            case ALLOWED_VALUES -> checkValues(rule.values(), at + "/values", errors);
            case NOT_NULL, UNIQUE -> {
                // no parameters
            }
        }
    }

    private static void checkBounds(RuleDefinition rule, RuleType type, String at, List<FieldError> errors) {
        if (rule.min() == null && rule.max() == null) {
            errors.add(new FieldError(at + "/min", "REQUIRED", "Give a minimum, a maximum or both."));
            return;
        }
        for (var bound : new java.math.BigDecimal[] {rule.min(), rule.max()}) {
            if (bound != null && (bound.precision() > 60 || Math.abs((long) bound.scale()) > 60)) {
                errors.add(new FieldError(at + (bound == rule.min() ? "/min" : "/max"), "OUT_OF_RANGE",
                        "A bound has at most 60 digits."));
                return;
            }
        }
        if (rule.min() != null && rule.max() != null && rule.min().compareTo(rule.max()) > 0) {
            errors.add(new FieldError(at + "/max", "OUT_OF_RANGE", "The maximum is below the minimum."));
        }
        if (type == RuleType.ROW_COUNT) {
            for (var bound : new java.math.BigDecimal[] {rule.min(), rule.max()}) {
                if (bound != null && (bound.signum() < 0 || bound.stripTrailingZeros().scale() > 0)) {
                    errors.add(new FieldError(at + (bound == rule.min() ? "/min" : "/max"), "INVALID",
                            "A row count bound is a whole number of at least 0."));
                    return;
                }
            }
        }
    }

    private static void checkPattern(String pattern, String at, List<FieldError> errors) {
        if (pattern == null || pattern.isEmpty()) {
            errors.add(new FieldError(at, "REQUIRED", "A PATTERN rule needs a regular expression."));
            return;
        }
        if (pattern.length() > MAX_PATTERN_LENGTH) {
            errors.add(new FieldError(at, "TOO_LONG",
                    "A pattern has at most " + MAX_PATTERN_LENGTH + " characters."));
            return;
        }
        try {
            Pattern.compile(pattern);
        } catch (PatternSyntaxException e) {
            errors.add(new FieldError(at, "INVALID", "The pattern is not a valid regular expression."));
        }
    }

    private static void checkValues(List<String> values, String at, List<FieldError> errors) {
        if (values == null || values.isEmpty()) {
            errors.add(new FieldError(at, "REQUIRED", "An ALLOWED_VALUES rule needs at least one value."));
            return;
        }
        if (values.size() > MAX_ALLOWED_VALUES) {
            errors.add(new FieldError(at, "TOO_MANY", "A rule allows at most " + MAX_ALLOWED_VALUES + " values."));
            return;
        }
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < values.size(); i++) {
            String value = values.get(i);
            if (value == null) {
                errors.add(new FieldError(at + "/" + i, "REQUIRED", "An allowed value cannot be null."));
            } else if (value.codePointCount(0, value.length()) > MAX_ALLOWED_VALUE_LENGTH) {
                errors.add(new FieldError(at + "/" + i, "TOO_LONG",
                        "An allowed value has at most " + MAX_ALLOWED_VALUE_LENGTH + " characters."));
            } else if (!seen.add(value)) {
                errors.add(new FieldError(at + "/" + i, "DUPLICATE", "The value is listed twice."));
            }
        }
    }

    private static void notAllowed(boolean present, String at, List<FieldError> errors) {
        if (present) {
            errors.add(new FieldError(at, "NOT_ALLOWED", "This rule type takes no such parameter."));
        }
    }
}
