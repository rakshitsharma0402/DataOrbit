package io.github.rakshitsharma0402.dataorbit.quality.api;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * The result of one rule in one evaluation: counts and line numbers only, never data values.
 *
 * @param ruleId       the rule
 * @param status       passed, failed, or not evaluable
 * @param failingCount how many records failed it
 * @param metrics      small numeric facts (records checked, distinct values) and, for {@code ERROR}, a
 *                     {@code reason} code
 * @param failingLines up to 20 line numbers (or record positions) of failing records
 */
public record RuleResult(UUID ruleId, QualityOutcome status, long failingCount, Map<String, Object> metrics,
        List<Long> failingLines) {

    /** The most failing line numbers kept per rule. */
    public static final int MAX_FAILING_LINES = 20;

    public RuleResult {
        Objects.requireNonNull(ruleId, "ruleId");
        Objects.requireNonNull(status, "status");
        metrics = Map.copyOf(metrics);
        failingLines = List.copyOf(failingLines);
        if (failingLines.size() > MAX_FAILING_LINES) {
            throw new IllegalArgumentException("at most " + MAX_FAILING_LINES + " failing lines");
        }
    }
}
