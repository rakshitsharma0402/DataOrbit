package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.csv;

import static io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationIssueCode.DUPLICATE_HEADER;
import static io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationIssueCode.EMPTY_FILE;
import static io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationIssueCode.INCONSISTENT_COLUMNS;
import static io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationIssueCode.MALFORMED_CSV;
import static io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationIssueCode.NO_DATA_RECORDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationIssue;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationOutcome;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationResult;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The issue budget (CSV-DIA-10). DIA-A, error priority, can't be built as a CSV fixture with the ten
 * codes (ADR-0004), so it is tested here directly.
 */
class IssueCollectorTest {

    private static final UUID DATASET = UUID.fromString("0b7e3c1e-6a8f-4c2e-9d55-0f2a4a3f9b10");
    private static final ValidationIssue WARNING = ValidationIssue.of(NO_DATA_RECORDS);

    @Test
    void keepsIssuesInOrderWithinTheBudget() {
        IssueCollector collector = new IssueCollector(3);
        collector.add(ValidationIssue.of(DUPLICATE_HEADER, 1));
        collector.add(ValidationIssue.of(INCONSISTENT_COLUMNS, 4));

        ValidationResult result = collector.result(DATASET);

        assertThat(result.outcome()).isEqualTo(ValidationOutcome.INVALID);
        assertThat(result.issues()).extracting(ValidationIssue::lineNumber).containsExactly(1L, 4L);
        assertThat(result.issuesTruncated()).isFalse();
        assertThat(collector.stopped()).isFalse();
    }

    @Test
    void csvDia10_diaA_anErrorDisplacesAWarningWhenTheBudgetIsFull() {
        IssueCollector collector = new IssueCollector(2);
        collector.add(ValidationIssue.of(INCONSISTENT_COLUMNS, 2));
        collector.add(WARNING);
        collector.add(ValidationIssue.of(INCONSISTENT_COLUMNS, 3));

        ValidationResult result = collector.result(DATASET);

        assertThat(result.issues()).extracting(ValidationIssue::code)
                .containsExactly(INCONSISTENT_COLUMNS, INCONSISTENT_COLUMNS);
        assertThat(result.issuesTruncated()).isTrue();
        assertThat(collector.stopped()).isFalse();
    }

    @Test
    void csvDia10_diaB_aFurtherIssueAfterAFullBudgetTruncatesAndStops() {
        IssueCollector collector = new IssueCollector(2);
        collector.add(ValidationIssue.of(INCONSISTENT_COLUMNS, 2));
        collector.add(ValidationIssue.of(INCONSISTENT_COLUMNS, 3));
        assertThat(collector.stopped()).isFalse();

        collector.add(ValidationIssue.of(INCONSISTENT_COLUMNS, 4));

        ValidationResult result = collector.result(DATASET);
        assertThat(result.issues()).extracting(ValidationIssue::lineNumber).containsExactly(2L, 3L);
        assertThat(result.issuesTruncated()).isTrue();
        assertThat(collector.stopped()).isTrue();
    }

    @Test
    void csvDia10_aWarningNeverDisplacesAnError() {
        IssueCollector collector = new IssueCollector(1);
        collector.add(ValidationIssue.of(INCONSISTENT_COLUMNS, 2));
        collector.add(WARNING);

        assertThat(collector.result(DATASET).issues()).extracting(ValidationIssue::code)
                .containsExactly(INCONSISTENT_COLUMNS);
    }

    @Test
    void csvDia10_diaC_aFatalIssueStopsWithoutTruncating() {
        IssueCollector collector = new IssueCollector(100);
        collector.fatal(ValidationIssue.of(MALFORMED_CSV, 7));

        ValidationResult result = collector.result(DATASET);
        assertThat(collector.stopped()).isTrue();
        assertThat(result.issues()).containsExactly(ValidationIssue.of(MALFORMED_CSV, 7));
        assertThat(result.issuesTruncated()).isFalse();
    }

    @Test
    void aFatalIssueBeyondAFullBudgetTruncates() {
        IssueCollector collector = new IssueCollector(1);
        collector.add(ValidationIssue.of(INCONSISTENT_COLUMNS, 2));
        collector.fatal(ValidationIssue.of(MALFORMED_CSV, 3));

        assertThat(collector.result(DATASET).issuesTruncated()).isTrue();
        assertThat(collector.stopped()).isTrue();
    }

    @Test
    void outcomeFollowsTheKeptIssues() {
        assertThat(new IssueCollector(1).result(DATASET).outcome()).isEqualTo(ValidationOutcome.VALID);

        IssueCollector warningOnly = new IssueCollector(1);
        warningOnly.add(WARNING);
        assertThat(warningOnly.result(DATASET).outcome()).isEqualTo(ValidationOutcome.VALID);
        assertThat(warningOnly.hasError()).isFalse();

        IssueCollector error = new IssueCollector(1);
        error.add(ValidationIssue.of(EMPTY_FILE));
        assertThat(error.result(DATASET).outcome()).isEqualTo(ValidationOutcome.INVALID);
        assertThat(error.hasError()).isTrue();
    }

    @Test
    void rejectsANonPositiveBudget() {
        assertThatIllegalArgumentException().isThrownBy(() -> new IssueCollector(0));
    }
}
