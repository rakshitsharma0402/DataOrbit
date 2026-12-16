package io.github.rakshitsharma0402.dataorbit.quality.domain;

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
import java.util.regex.Matcher;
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
    private final Matcher matcher;
    private final BudgetedText patternInput = BudgetedText.reusable();
    // RANGE bounds as plain decimals (FieldSlot.isPlain), when they are representable as such.
    private final boolean plainMin;
    private final long minUnscaled;
    private final int minScale;
    private final boolean plainMax;
    private final long maxUnscaled;
    private final int maxScale;
    private final Set<String> allowed;
    private final DistinctHashes distinct;
    private final FieldSlot slot;
    private final List<Long> failingLines = new ArrayList<>();
    private long checked;
    private long failing;
    private boolean columnSeen;
    private String errorReason;

    /** A check of {@code rule}, reading its column from {@code slot} ({@code null} for row count). */
    RuleCheck(RuleView rule, FieldSlot slot) {
        this.rule = rule;
        this.slot = slot;
        this.definition = rule.definition();
        this.pattern = definition.pattern() == null ? null : Pattern.compile(definition.pattern());
        this.matcher = pattern == null ? null : pattern.matcher("");
        this.allowed = definition.values() == null ? null : new HashSet<>(definition.values());
        this.distinct = switch (definition.type()) {
            case UNIQUE -> new DistinctHashes();
            default -> null;
        };
        BigDecimal min = definition.min() == null ? null : plainForm(definition.min());
        BigDecimal max = definition.max() == null ? null : plainForm(definition.max());
        this.plainMin = min != null;
        this.minUnscaled = plainMin ? min.unscaledValue().longValue() : 0;
        this.minScale = plainMin ? min.scale() : 0;
        this.plainMax = max != null;
        this.maxUnscaled = plainMax ? max.unscaledValue().longValue() : 0;
        this.maxScale = plainMax ? max.scale() : 0;
    }

    /** {@code bound} with a scale of 0 to 18 and at most 18 digits, or {@code null} if it has none. */
    private static BigDecimal plainForm(BigDecimal bound) {
        BigDecimal form = bound.scale() < 0 ? bound.setScale(0) : bound;
        return form.scale() <= 18 && form.precision() <= 18 ? form : null;
    }

    /** Checks the record numbered {@code recordNumber}, whose values are already in the slots. */
    void accept(long line, long recordNumber) {
        if (errorReason != null) {
            return;
        }
        switch (definition.type()) {
            case ROW_COUNT -> checked++;
            case NOT_NULL -> {
                boolean present = slot.presentIn(recordNumber);
                columnSeen |= present;
                checked++;
                if (!present || slot.isEmpty()) {
                    fail(line);
                }
            }
            default -> acceptValue(line, recordNumber);
        }
    }

    private void acceptValue(long line, long recordNumber) {
        if (!slot.presentIn(recordNumber)) {
            return;
        }
        columnSeen = true;
        if (slot.isEmpty()) {
            return;
        }
        checked++;
        boolean passes;
        switch (definition.type()) {
            case UNIQUE -> {
                try {
                    passes = distinct.add(slot.text());
                } catch (DistinctHashes.CapacityExceeded e) {
                    errorReason = TOO_MANY_DISTINCT_VALUES;
                    return;
                }
            }
            case RANGE -> {
                if (slot.isPlain() && (definition.min() == null || plainMin)
                        && (definition.max() == null || plainMax)) {
                    passes = (definition.min() == null
                                    || ColumnStats.compare(slot.unscaled(), slot.scale(), minUnscaled, minScale) >= 0)
                            && (definition.max() == null
                                    || ColumnStats.compare(slot.unscaled(), slot.scale(), maxUnscaled, maxScale) <= 0);
                    break;
                }
                BigDecimal number = slot.number();
                passes = number != null
                        && (definition.min() == null || number.compareTo(definition.min()) >= 0)
                        && (definition.max() == null || number.compareTo(definition.max()) <= 0);
            }
            case PATTERN -> {
                try {
                    passes = matcher.reset(patternInput.reset(slot.text())).matches();
                } catch (BudgetedText.TooCostly e) {
                    errorReason = PATTERN_TOO_COSTLY;
                    return;
                }
            }
            case ALLOWED_VALUES -> passes = allowed.contains(slot.text());
            default -> throw new IllegalStateException("unexpected rule type");
        }
        if (!passes) {
            fail(line);
        }
    }

    private void fail(long line) {
        failing++;
        if (failingLines.size() < RuleResult.MAX_FAILING_LINES) {
            failingLines.add(line);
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
