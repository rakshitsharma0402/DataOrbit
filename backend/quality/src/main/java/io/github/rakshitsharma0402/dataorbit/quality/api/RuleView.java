package io.github.rakshitsharma0402.dataorbit.quality.api;

import java.util.Objects;
import java.util.UUID;

/**
 * A recorded rule.
 *
 * @param ruleId     the rule
 * @param position   its place in the rule set, from 0
 * @param definition what it checks
 */
public record RuleView(UUID ruleId, int position, RuleDefinition definition) {

    public RuleView {
        Objects.requireNonNull(ruleId, "ruleId");
        Objects.requireNonNull(definition, "definition");
    }
}
