package io.github.rakshitsharma0402.dataorbit.quality.domain;

import io.github.rakshitsharma0402.dataorbit.formats.api.DataRecord;
import io.github.rakshitsharma0402.dataorbit.quality.api.ColumnProfile;
import io.github.rakshitsharma0402.dataorbit.quality.api.QualityEvaluation;
import io.github.rakshitsharma0402.dataorbit.quality.api.QualityOutcome;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleResult;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleSetView;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleSeverity;
import java.util.ArrayList;
import java.util.HashMap;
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
    private final Map<String, FieldSlot> slots = new HashMap<>();
    private final List<ColumnStats> columns = new ArrayList<>();
    // The slots of the previous record by field position: records of one file usually repeat the
    // same keys (the same String instances) in the same order, so most fields skip the map lookup.
    private String[] keys = new String[0];
    private FieldSlot[] byPosition = new FieldSlot[0];
    private long rowCount;

    /** An evaluation of {@code ruleSet}, or of no rules when it is {@code null}. */
    public RecordEvaluation(RuleSetView ruleSet) {
        this.ruleSet = ruleSet;
        if (ruleSet != null) {
            ruleSet.rules().forEach(rule -> {
                String column = rule.definition().column();
                checks.add(new RuleCheck(rule, column == null ? null : slots.computeIfAbsent(column, FieldSlot::new)));
            });
        }
    }

    /** Feeds one record. */
    public void accept(DataRecord record) {
        rowCount++;
        int position = 0;
        for (Map.Entry<String, Object> field : record.values().entrySet()) {
            String key = field.getKey();
            FieldSlot slot = position < keys.length && keys[position] == key ? byPosition[position] : slotOf(key);
            if (position >= keys.length) {
                keys = java.util.Arrays.copyOf(keys, Math.max(8, keys.length * 2));
                byPosition = java.util.Arrays.copyOf(byPosition, keys.length);
            }
            keys[position] = key;
            byPosition[position] = slot;
            position++;
            if (slot == null) {
                continue;
            }
            slot.set(rowCount, field.getValue());
            if (slot.stats() != null) {
                slot.stats().accept(slot);
            }
        }
        for (RuleCheck check : checks) {
            check.accept(record.line(), rowCount);
        }
    }

    /**
     * The same as {@link #accept(DataRecord)} for a text record given as names and values (the CSV
     * provider's validation pass), without building a map per record. Keeps no reference to the lists.
     */
    public void accept(long line, List<String> names, List<String> values) {
        rowCount++;
        int count = Math.min(names.size(), values.size());
        for (int position = 0; position < count; position++) {
            String key = names.get(position);
            FieldSlot slot = position < keys.length && keys[position] == key ? byPosition[position] : slotOf(key);
            if (position >= keys.length) {
                keys = java.util.Arrays.copyOf(keys, Math.max(8, keys.length * 2));
                byPosition = java.util.Arrays.copyOf(byPosition, keys.length);
            }
            keys[position] = key;
            byPosition[position] = slot;
            if (slot == null) {
                continue;
            }
            slot.set(rowCount, values.get(position));
            if (slot.stats() != null) {
                slot.stats().accept(slot);
            }
        }
        for (RuleCheck check : checks) {
            check.accept(line, rowCount);
        }
    }

    /** The slot of a field, created (and profiled while fewer than the limit are) on first sight. */
    private FieldSlot slotOf(String key) {
        FieldSlot slot = slots.get(key);
        if (slot == null) {
            if (columns.size() >= MAX_PROFILED_COLUMNS) {
                return null;
            }
            slot = new FieldSlot(key);
            slots.put(key, slot);
        }
        if (slot.stats() == null && columns.size() < MAX_PROFILED_COLUMNS) {
            ColumnStats stats = new ColumnStats(slot.name());
            slot.profile(stats);
            columns.add(stats);
        }
        return slot;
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
        List<ColumnProfile> profiles = columns.stream().map(c -> c.finish(rowCount)).toList();
        return new QualityEvaluation(ruleSet, results, outcome, rowCount, profiles);
    }
}
