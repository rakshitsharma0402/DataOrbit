package io.github.rakshitsharma0402.dataorbit.quality.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import io.github.rakshitsharma0402.dataorbit.quality.domain.RuleValidation;
import java.util.List;

/**
 * The checks a list of rules must pass before it can be evaluated, the same for an asset's rule set
 * and for the rules of a pipeline quality node (specification 06): limits, bounds, patterns and
 * allowed values. Pure; field names are JSON Pointers below {@code /rules/<index>}.
 */
public final class QualityRuleChecks {

    private QualityRuleChecks() {
    }

    /** The problems of the rules, empty when they can be evaluated. */
    public static List<FieldError> problems(List<RuleDefinition> rules) {
        return RuleValidation.problems(rules);
    }
}
