package io.github.rakshitsharma0402.dataorbit.quality.domain;

import io.github.rakshitsharma0402.dataorbit.formats.api.DataRecord;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleDefinition;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleSetView;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleSeverity;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleType;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleView;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Test helpers: rule definitions, rule sets and records. */
final class Rules {

    private Rules() {
    }

    static RuleDefinition rule(RuleType type, String column) {
        return new RuleDefinition(type, column, null, null, null, null, RuleSeverity.ERROR);
    }

    static RuleDefinition range(String column, String min, String max) {
        return new RuleDefinition(RuleType.RANGE, column, min == null ? null : new BigDecimal(min),
                max == null ? null : new BigDecimal(max), null, null, RuleSeverity.ERROR);
    }

    static RuleDefinition rowCount(String min, String max) {
        return new RuleDefinition(RuleType.ROW_COUNT, null, min == null ? null : new BigDecimal(min),
                max == null ? null : new BigDecimal(max), null, null, RuleSeverity.ERROR);
    }

    static RuleDefinition pattern(String column, String pattern) {
        return new RuleDefinition(RuleType.PATTERN, column, null, null, pattern, null, RuleSeverity.ERROR);
    }

    static RuleDefinition allowed(String column, String... values) {
        return new RuleDefinition(RuleType.ALLOWED_VALUES, column, null, null, null, List.of(values),
                RuleSeverity.ERROR);
    }

    static RuleDefinition warning(RuleDefinition rule) {
        return new RuleDefinition(rule.type(), rule.column(), rule.min(), rule.max(), rule.pattern(), rule.values(),
                RuleSeverity.WARNING);
    }

    static RuleSetView set(RuleDefinition... rules) {
        List<RuleView> views = new ArrayList<>();
        for (int i = 0; i < rules.length; i++) {
            views.add(new RuleView(UUID.randomUUID(), i, rules[i]));
        }
        return new RuleSetView(UUID.randomUUID(), new AssetId(UUID.randomUUID()), 1, views, Instant.EPOCH);
    }

    /** A record from alternating names and values. */
    static DataRecord row(long line, Object... namesAndValues) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            values.put((String) namesAndValues[i], namesAndValues[i + 1]);
        }
        return new DataRecord(line, values);
    }
}
