package io.github.rakshitsharma0402.dataorbit.quality.domain;

import static io.github.rakshitsharma0402.dataorbit.quality.domain.Rules.allowed;
import static io.github.rakshitsharma0402.dataorbit.quality.domain.Rules.pattern;
import static io.github.rakshitsharma0402.dataorbit.quality.domain.Rules.range;
import static io.github.rakshitsharma0402.dataorbit.quality.domain.Rules.rowCount;
import static io.github.rakshitsharma0402.dataorbit.quality.domain.Rules.rule;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleDefinition;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleSeverity;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleType;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class RuleValidationTest {

    @Test
    void acceptsAValidRuleOfEachType() {
        assertThat(RuleValidation.problems(List.of(rule(RuleType.NOT_NULL, "a"), rule(RuleType.UNIQUE, "a"),
                range("a", "0", null), pattern("a", "\\d+"), allowed("a", "x", "y"), rowCount("1", "1")))).isEmpty();
    }

    @Test
    void reportsOneFieldErrorPerProblemWithItsPointer() {
        List<FieldError> problems = RuleValidation.problems(List.of(
                rule(RuleType.NOT_NULL, null),
                new RuleDefinition(RuleType.ROW_COUNT, "a", BigDecimal.ONE, null, null, null, RuleSeverity.ERROR),
                range("a", null, null),
                range("a", "5", "1"),
                pattern("a", "("),
                allowed("a", "x", "x"),
                new RuleDefinition(RuleType.NOT_NULL, "a", BigDecimal.ONE, null, null, null, null),
                rowCount("1.5", null)));

        assertThat(problems).extracting(FieldError::field).containsExactly("/rules/0/column", "/rules/1/column",
                "/rules/2/min", "/rules/3/max", "/rules/4/pattern", "/rules/5/values/1", "/rules/6/min",
                "/rules/7/min");
        assertThat(problems).extracting(FieldError::code).containsExactly("REQUIRED", "NOT_ALLOWED", "REQUIRED",
                "OUT_OF_RANGE", "INVALID", "DUPLICATE", "NOT_ALLOWED", "INVALID");
    }

    @Test
    void limitsTheNumberOfRulesAndOfUniqueRules() {
        assertThat(RuleValidation.problems(Collections.nCopies(51, rule(RuleType.NOT_NULL, "a"))))
                .extracting(FieldError::code).containsExactly("TOO_MANY");
        assertThat(RuleValidation.problems(Collections.nCopies(4, rule(RuleType.UNIQUE, "a"))))
                .extracting(FieldError::code).containsExactly("TOO_MANY_UNIQUE");
    }
}
