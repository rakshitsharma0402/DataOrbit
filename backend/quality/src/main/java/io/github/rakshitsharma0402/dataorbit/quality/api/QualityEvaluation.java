package io.github.rakshitsharma0402.dataorbit.quality.api;

import java.util.List;
import java.util.Objects;

/**
 * What one evaluation found, held in memory between the read and the finalize transaction. Its size is
 * bounded by the number of rules and columns, never by the number of records.
 *
 * @param ruleSet  the rule set evaluated, or {@code null} when the asset has none
 * @param results  one result per rule of the set, in order
 * @param outcome  the overall outcome
 * @param rowCount the records read
 * @param columns  the column profiles, in file order
 */
public record QualityEvaluation(RuleSetView ruleSet, List<RuleResult> results, QualityOutcome outcome, long rowCount,
        List<ColumnProfile> columns) {

    public QualityEvaluation {
        results = List.copyOf(results);
        Objects.requireNonNull(outcome, "outcome");
        columns = List.copyOf(columns);
        if ((ruleSet == null ? 0 : ruleSet.rules().size()) != results.size()) {
            throw new IllegalArgumentException("one result per rule");
        }
    }
}
