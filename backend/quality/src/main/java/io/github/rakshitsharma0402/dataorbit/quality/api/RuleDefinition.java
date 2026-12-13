package io.github.rakshitsharma0402.dataorbit.quality.api;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

/**
 * One rule as defined. Which parameters apply depends on the type: {@code min}/{@code max} for
 * {@code RANGE} and {@code ROW_COUNT}, {@code pattern} for {@code PATTERN}, {@code values} for
 * {@code ALLOWED_VALUES}; the others must be {@code null}. Checked by {@link RuleSetCommands#define}.
 *
 * @param type     the rule type
 * @param column   the column (field) the rule checks; {@code null} for {@code ROW_COUNT}
 * @param min      the inclusive minimum, or {@code null}
 * @param max      the inclusive maximum, or {@code null}
 * @param pattern  a regular expression matched against the whole value, or {@code null}
 * @param values   the allowed values, or {@code null}
 * @param severity whether a failure fails the report
 */
public record RuleDefinition(RuleType type, String column, BigDecimal min, BigDecimal max, String pattern,
        List<String> values, RuleSeverity severity) {

    public RuleDefinition {
        Objects.requireNonNull(type, "type");
        values = values == null ? null : List.copyOf(values);
        severity = severity == null ? RuleSeverity.ERROR : severity;
    }
}
