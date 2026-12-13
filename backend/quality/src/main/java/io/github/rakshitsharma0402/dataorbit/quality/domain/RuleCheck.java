package io.github.rakshitsharma0402.dataorbit.quality.domain;

import io.github.rakshitsharma0402.dataorbit.formats.api.DataRecord;
import io.github.rakshitsharma0402.dataorbit.quality.api.QualityOutcome;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleDefinition;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleResult;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleView;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Evaluates one rule over a stream of records, one record at a time. State is bounded: counters, at
 * most {@link RuleResult#MAX_FAILING_LINES} line numbers, and for {@code UNIQUE} a hash set of at most
 * {@link DistinctHashes#MAX_DISTINCT} entries. Results never contain data values.
 */
final class RuleCheck {

    /** Reason codes of a rule that could not be evaluated, in its metrics. */
    static final String UNKNOWN_COLUMN = "UNKNOWN_COLUMN";
    static final String TOO_MANY_DISTINCT_VALUES = "TOO_MANY_DISTINCT_VALUES";
    static final String PATTERN_TOO_COSTLY = "PATTERN_TOO_COSTLY";

    private final RuleView rule;
    private final RuleDefinition definition;
    private final Pattern pattern;
    private final Set<String> allowed;
    private final DistinctHashes distinct;
    private final List<Long> failingLines = new ArrayList<>();
    private long checked;
    private long failing;
    private boolean columnSeen;
    private String errorReason;

    RuleCheck(RuleView rule) {
        this.rule = rule;
        this.definition = rule.definition();
        this.pattern = definition.pattern() == null ? null : Pattern.compile(definition.pattern());
        this.allowed = definition.values() == null ? null : new HashSet<>(definition.values());
        this.distinct = switch (definition.type()) {
            case UNIQUE -> new DistinctHashes();
            default -> null;
        };
    }

    void accept(DataRecord record) {
        if (errorReason != null) {
            return;
        }
        switch (definition.type()) {
            case ROW_COUNT -> checked++;
            case NOT_NULL -> {
                Map<String, Object> values = record.values();
                Object value = values.get(definition.column());
                columnSeen |= values.containsKey(definition.column());
                checked++;
                if (Values.isEmpty(value)) {
                    fail(record);
                }
            }
            default -> acceptValue(record);
        }
    }

    private void acceptValue(DataRecord record) {
        Map<String, Object> values = record.values();
        if (!values.containsKey(definition.column())) {
            return;
        }
        columnSeen = true;
        Object value = values.get(definition.column());
        if (Values.isEmpty(value)) {
            return;
        }
        checked++;
        boolean passes;
        switch (definition.type()) {
            case UNIQUE -> {
                try {
                    passes = distinct.add(Values.text(value));
                } catch (DistinctHashes.CapacityExceeded e) {
                    errorReason = TOO_MANY_DISTINCT_VALUES;
                    return;
                }
            }
            case RANGE -> {
                BigDecimal number = Values.isNested(value) ? null : Values.number(value);
                passes = number != null
                        && (definition.min() == null || number.compareTo(definition.min()) >= 0)
                        && (definition.max() == null || number.compareTo(definition.max()) <= 0);
            }
            case PATTERN -> {
                try {
                    passes = pattern.matcher(BudgetedText.of(Values.text(value))).matches();
                } catch (BudgetedText.TooCostly e) {
                    errorReason = PATTERN_TOO_COSTLY;
                    return;
                }
            }
            case ALLOWED_VALUES -> passes = allowed.contains(Values.text(value));
            default -> throw new IllegalStateException("unexpected rule type");
        }
        if (!passes) {
            fail(record);
        }
    }

    private void fail(DataRecord record) {
        failing++;
        if (failingLines.size() < RuleResult.MAX_FAILING_LINES) {
            failingLines.add(record.line());
        }
    }

    RuleResult finish(long rowCount) {
        Map<String, Object> metrics = new LinkedHashMap<>();
        if (errorReason == null && definition.column() != null && rowCount > 0 && !columnSeen) {
            errorReason = UNKNOWN_COLUMN;
        }
        if (errorReason != null) {
            metrics.put("reason", errorReason);
            return new RuleResult(rule.ruleId(), QualityOutcome.ERROR, 0, metrics, List.of());
        }
        metrics.put("checked", checked);
        if (distinct != null) {
            metrics.put("distinct", distinct.size());
        }
        if (definition.type() == io.github.rakshitsharma0402.dataorbit.quality.api.RuleType.ROW_COUNT) {
            BigDecimal rows = BigDecimal.valueOf(rowCount);
            boolean within = (definition.min() == null || rows.compareTo(definition.min()) >= 0)
                    && (definition.max() == null || rows.compareTo(definition.max()) <= 0);
            metrics.put("rows", rowCount);
            return new RuleResult(rule.ruleId(), within ? QualityOutcome.PASSED : QualityOutcome.FAILED, 0, metrics,
                    List.of());
        }
        return new RuleResult(rule.ruleId(), failing == 0 ? QualityOutcome.PASSED : QualityOutcome.FAILED, failing,
                metrics, failingLines);
    }

    RuleView rule() {
        return rule;
    }
}
