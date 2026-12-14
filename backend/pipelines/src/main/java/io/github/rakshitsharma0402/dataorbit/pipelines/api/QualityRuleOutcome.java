package io.github.rakshitsharma0402.dataorbit.pipelines.api;

import java.util.List;
import java.util.Objects;

/**
 * The result of one rule of a quality node. Never contains data values.
 *
 * @param rule          the rule kind as written ({@code notNull}, {@code unique}, ...)
 * @param column        the checked column, or null for {@code rowCount}
 * @param status        {@code PASSED}, {@code FAILED} or {@code ERROR}
 * @param failingCount  how many rows failed the rule
 * @param failingLines  up to 20 row numbers (from 1) of failing rows
 */
public record QualityRuleOutcome(String rule, String column, String status, long failingCount, List<Long> failingLines) {

    public QualityRuleOutcome {
        Objects.requireNonNull(rule, "rule");
        Objects.requireNonNull(status, "status");
        failingLines = List.copyOf(failingLines);
    }
}
