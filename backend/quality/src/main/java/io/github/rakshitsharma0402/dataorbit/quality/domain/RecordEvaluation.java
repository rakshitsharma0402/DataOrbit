package io.github.rakshitsharma0402.dataorbit.quality.domain;

import io.github.rakshitsharma0402.dataorbit.formats.api.DataRecord;
import io.github.rakshitsharma0402.dataorbit.quality.api.ColumnProfile;
import io.github.rakshitsharma0402.dataorbit.quality.api.QualityEvaluation;
import io.github.rakshitsharma0402.dataorbit.quality.api.QualityOutcome;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleResult;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleSetView;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleSeverity;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One pass over a version's records: every rule of the set and the profile of every column, fed one
 * record at a time. Memory is bounded by the rules and by {@link #MAX_PROFILED_COLUMNS} columns.
 */
public final class RecordEvaluation {

    /** The most columns profiled, in order of first appearance; later columns are not profiled. */
    public static final int MAX_PROFILED_COLUMNS = 256;

    private final RuleSetView ruleSet;
    private final List<RuleCheck> checks = new ArrayList<>();
    private final Map<String, ColumnStats> columns = new LinkedHashMap<>();
    private long rowCount;

    /** An evaluation of {@code ruleSet}, or of no rules when it is {@code null}. */
    public RecordEvaluation(RuleSetView ruleSet) {
        this.ruleSet = ruleSet;
        if (ruleSet != null) {
            ruleSet.rules().forEach(rule -> checks.add(new RuleCheck(rule)));
        }
    }

    /** Feeds one record. */
    public void accept(DataRecord record) {
        rowCount++;
        for (Map.Entry<String, Object> field : record.values().entrySet()) {
            ColumnStats stats = columns.get(field.getKey());
            if (stats == null && columns.size() < MAX_PROFILED_COLUMNS) {
                stats = new ColumnStats(field.getKey());
                columns.put(field.getKey(), stats);
            }
            if (stats != null) {
                stats.accept(field.getValue());
            }
        }
        for (RuleCheck check : checks) {
            check.accept(record);
        }
    }

    /** The results, outcome and profile after the last record. */
    public QualityEvaluation finish() {
        List<RuleResult> results = new ArrayList<>(checks.size());
        boolean error = false;
        boolean failed = false;
        for (RuleCheck check : checks) {
            RuleResult result = check.finish(rowCount);
            results.add(result);
            error |= result.status() == QualityOutcome.ERROR;
            failed |= result.status() == QualityOutcome.FAILED
                    && check.rule().definition().severity() == RuleSeverity.ERROR;
        }
        QualityOutcome outcome = error ? QualityOutcome.ERROR : failed ? QualityOutcome.FAILED : QualityOutcome.PASSED;
        List<ColumnProfile> profiles = columns.values().stream().map(c -> c.finish(rowCount)).toList();
        return new QualityEvaluation(ruleSet, results, outcome, rowCount, profiles);
    }
}
