package io.github.rakshitsharma0402.dataorbit.quality.domain;

import static io.github.rakshitsharma0402.dataorbit.quality.domain.Rules.allowed;
import static io.github.rakshitsharma0402.dataorbit.quality.domain.Rules.pattern;
import static io.github.rakshitsharma0402.dataorbit.quality.domain.Rules.range;
import static io.github.rakshitsharma0402.dataorbit.quality.domain.Rules.row;
import static io.github.rakshitsharma0402.dataorbit.quality.domain.Rules.rowCount;
import static io.github.rakshitsharma0402.dataorbit.quality.domain.Rules.rule;
import static io.github.rakshitsharma0402.dataorbit.quality.domain.Rules.set;
import static io.github.rakshitsharma0402.dataorbit.quality.domain.Rules.warning;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.formats.api.DataRecord;
import io.github.rakshitsharma0402.dataorbit.quality.api.ColumnProfile;
import io.github.rakshitsharma0402.dataorbit.quality.api.QualityEvaluation;
import io.github.rakshitsharma0402.dataorbit.quality.api.QualityOutcome;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleResult;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleSetView;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleType;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RecordEvaluationTest {

    private static final List<DataRecord> PEOPLE = List.of(
            row(2, "id", "1", "name", "Ada", "age", "36", "country", "UK", "email", "ada@example.org"),
            row(3, "id", "2", "name", "", "age", "151", "country", "FR", "email", "not-an-email"),
            row(4, "id", "2", "name", "Grace", "age", "x", "country", "XX", "email", "grace@example.org"),
            row(5, "id", "4", "name", "Linus", "age", "", "country", "UK", "email", ""));

    private static QualityEvaluation evaluate(RuleSetView set, List<DataRecord> records) {
        RecordEvaluation evaluation = new RecordEvaluation(set);
        records.forEach(evaluation::accept);
        return evaluation.finish();
    }

    @Test
    void reportsEachRuleTypeWithCountsAndLineNumbersOnly() {
        QualityEvaluation result = evaluate(set(
                rule(RuleType.NOT_NULL, "name"),
                rule(RuleType.UNIQUE, "id"),
                range("age", "0", "130"),
                pattern("email", "[^@]+@[^@]+"),
                allowed("country", "UK", "FR"),
                rowCount("1", "10")), PEOPLE);

        List<RuleResult> r = result.results();
        assertThat(r.get(0).status()).isEqualTo(QualityOutcome.FAILED);
        assertThat(r.get(0).failingCount()).isEqualTo(1);
        assertThat(r.get(0).failingLines()).containsExactly(3L);
        assertThat(r.get(1).failingLines()).containsExactly(4L);
        assertThat(r.get(1).metrics()).containsEntry("distinct", 3);
        // 151 is out of range and "x" is not a number; the empty age is not checked.
        assertThat(r.get(2).failingLines()).containsExactly(3L, 4L);
        assertThat(r.get(2).metrics()).containsEntry("checked", 3L);
        assertThat(r.get(3).failingLines()).containsExactly(3L);
        assertThat(r.get(4).failingLines()).containsExactly(4L);
        assertThat(r.get(5).status()).isEqualTo(QualityOutcome.PASSED);
        assertThat(r.get(5).metrics()).containsEntry("rows", 4L);
        assertThat(result.outcome()).isEqualTo(QualityOutcome.FAILED);
        assertThat(result.rowCount()).isEqualTo(4);
        // No data value appears in any result.
        assertThat(r.toString()).doesNotContain("Ada", "not-an-email", "XX");
    }

    @Test
    void aFailingWarningRuleDoesNotFailTheReport() {
        QualityEvaluation result = evaluate(set(warning(rule(RuleType.NOT_NULL, "name")),
                rule(RuleType.NOT_NULL, "id")), PEOPLE);

        assertThat(result.results().get(0).status()).isEqualTo(QualityOutcome.FAILED);
        assertThat(result.outcome()).isEqualTo(QualityOutcome.PASSED);
    }

    @Test
    void aRuleOnAColumnNoRecordHasCannotBeEvaluated() {
        QualityEvaluation result = evaluate(set(rule(RuleType.NOT_NULL, "missing"), rowCount("5", null)), PEOPLE);

        assertThat(result.results().get(0).status()).isEqualTo(QualityOutcome.ERROR);
        assertThat(result.results().get(0).metrics()).containsEntry("reason", "UNKNOWN_COLUMN");
        assertThat(result.results().get(1).status()).isEqualTo(QualityOutcome.FAILED);
        assertThat(result.outcome()).isEqualTo(QualityOutcome.ERROR);
    }

    @Test
    void aCostlyPatternIsReportedAsNotEvaluableInsteadOfStallingTheJob() {
        List<DataRecord> records = List.of(row(1, "v", "a".repeat(40)));

        QualityEvaluation result = evaluate(set(pattern("v", "((a+)+)\\2b")), records);

        assertThat(result.results().getFirst().status()).isEqualTo(QualityOutcome.ERROR);
        assertThat(result.results().getFirst().metrics()).containsEntry("reason", "PATTERN_TOO_COSTLY");
    }

    @Test
    void keepsAtMostTwentyFailingLines() {
        List<DataRecord> records = new java.util.ArrayList<>();
        for (int i = 1; i <= 100; i++) {
            records.add(row(i, "v", ""));
        }

        RuleResult result = evaluate(set(rule(RuleType.NOT_NULL, "v")), records).results().getFirst();

        assertThat(result.failingCount()).isEqualTo(100);
        assertThat(result.failingLines()).hasSize(RuleResult.MAX_FAILING_LINES).startsWith(1L, 2L);
    }

    @Test
    void withoutRulesOnlyProfilesAndPasses() {
        QualityEvaluation result = evaluate(null, PEOPLE);

        assertThat(result.results()).isEmpty();
        assertThat(result.outcome()).isEqualTo(QualityOutcome.PASSED);
        assertThat(result.columns()).extracting(ColumnProfile::name)
                .containsExactly("id", "name", "age", "country", "email");
    }

    @Test
    void profilesEmptyCountsAndNumericOrTextExtremes() {
        List<ColumnProfile> columns = evaluate(null, PEOPLE).columns();

        assertThat(columns.get(0)).isEqualTo(new ColumnProfile("id", 0, true, "1", "4"));
        assertThat(columns.get(1)).isEqualTo(new ColumnProfile("name", 1, false, "Ada", "Linus"));
        // "x" makes the age column text: extremes compare as text.
        assertThat(columns.get(2)).isEqualTo(new ColumnProfile("age", 1, false, "151", "x"));
    }

    @Test
    void profilesJsonValuesAndCountsMissingFieldsAsEmpty() {
        List<DataRecord> records = List.of(
                row(1, "amount", 10L, "price", new BigDecimal("2.50"), "tags", List.of("a")),
                row(2, "amount", 3.25d, "price", null, "tags", Map.of("k", 1)),
                row(3, "amount", -7L));

        List<ColumnProfile> columns = evaluate(set(range("amount", "-10", "10")), records).columns();

        assertThat(columns.get(0)).isEqualTo(new ColumnProfile("amount", 0, true, "-7", "10"));
        assertThat(columns.get(1)).isEqualTo(new ColumnProfile("price", 2, true, "2.50", "2.50"));
        assertThat(columns.get(2).numeric()).isFalse();
        assertThat(columns.get(2).emptyCount()).isEqualTo(1);
    }

    @Test
    void cutsLongTextExtremesTo256Characters() {
        String longValue = "z".repeat(1000);

        ColumnProfile column = evaluate(null, List.of(row(1, "t", longValue))).columns().getFirst();

        assertThat(column.maximum()).hasSize(ColumnStats.TEXT_LIMIT);
    }

    @Test
    void rangeChecksGiveTheSameResultOnTheFastAndTheGeneralPath() {
        // Text values take the plain-decimal path; the same numbers as BigDecimal take the general path.
        List<String> texts = List.of("0", "-1", "0.5", "999.999", "1000", "1000.0001", " 12 ", "1e2", "-0.00",
                "1234567890123456789", "500.000000000000000001", "x");
        List<String[]> bounds = List.of(new String[] {"0", "1000"}, new String[] {"0.5", null},
                new String[] {null, "1E+3"}, new String[] {"-1e-20", "1e20"}, new String[] {"500", "500.000000000000000001"});
        for (String[] bound : bounds) {
            RuleSetView set = set(range("v", bound[0], bound[1]));
            List<DataRecord> asText = new java.util.ArrayList<>();
            List<DataRecord> asNumbers = new java.util.ArrayList<>();
            List<Long> expected = new java.util.ArrayList<>();
            long line = 1;
            for (String text : texts) {
                asText.add(row(line, "v", text));
                BigDecimal number = Values.number(text);
                asNumbers.add(row(line, "v", number == null ? text : number));
                boolean passes = number != null
                        && (bound[0] == null || number.compareTo(new BigDecimal(bound[0])) >= 0)
                        && (bound[1] == null || number.compareTo(new BigDecimal(bound[1])) <= 0);
                if (!passes) {
                    expected.add(line);
                }
                line++;
            }
            assertThat(evaluate(set, asText).results().getFirst().failingLines())
                    .as("text, bounds %s..%s", bound[0], bound[1]).isEqualTo(expected);
            assertThat(evaluate(set, asNumbers).results().getFirst().failingLines())
                    .as("numbers, bounds %s..%s", bound[0], bound[1]).isEqualTo(expected);
        }
    }
}
