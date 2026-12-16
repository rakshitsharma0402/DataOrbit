package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class ValidationIssueCodeTest {

    @Test
    void hasExactlyTheTenHandbookCodes() {
        assertThat(ValidationIssueCode.values())
                .extracting(Enum::name)
                .containsExactlyInAnyOrder(
                        "EMPTY_FILE",
                        "INVALID_ENCODING",
                        "MALFORMED_CSV",
                        "EMPTY_HEADER",
                        "DUPLICATE_HEADER",
                        "INCONSISTENT_COLUMNS",
                        "FIELD_TOO_LARGE",
                        "RECORD_TOO_LARGE",
                        "TOO_MANY_COLUMNS",
                        "NO_DATA_RECORDS");
    }

    @Test
    void noDataRecordsIsTheOnlyWarningAndTheOtherNineAreErrors() {
        Set<ValidationIssueCode> warnings = Arrays.stream(ValidationIssueCode.values())
                .filter(code -> code.severity() == ValidationSeverity.WARNING)
                .collect(Collectors.toSet());

        assertThat(warnings).containsExactly(ValidationIssueCode.NO_DATA_RECORDS);
        assertThat(ValidationIssueCode.values())
                .filteredOn(code -> code.severity() == ValidationSeverity.ERROR)
                .hasSize(9);
    }

    @Test
    void everyCodeHasItsOwnShortSingleLineMessage() {
        for (ValidationIssueCode code : ValidationIssueCode.values()) {
            assertThat(code.message()).as(code.name()).isNotBlank().hasSizeLessThanOrEqualTo(120).doesNotContain("\n", "\r");
        }
        assertThat(Arrays.stream(ValidationIssueCode.values()).map(ValidationIssueCode::message).distinct())
                .hasSize(ValidationIssueCode.values().length);
    }

    @Test
    void severityAndOutcomeHaveExactlyTheHandbookValues() {
        assertThat(ValidationSeverity.values()).extracting(Enum::name).containsExactly("ERROR", "WARNING");
        assertThat(ValidationOutcome.values()).extracting(Enum::name).containsExactly("VALID", "INVALID");
    }
}
