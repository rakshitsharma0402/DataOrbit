package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation;

import static io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationIssueCode.EMPTY_HEADER;
import static io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationIssueCode.FIELD_TOO_LARGE;
import static io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationIssueCode.NO_DATA_RECORDS;
import static io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationOutcome.INVALID;
import static io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationOutcome.VALID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ValidationResultTest {

    private static final UUID DATASET = UUID.fromString("0b7e3c1e-6a8f-4c2e-9d55-0f2a4a3f9b10");
    private static final ValidationIssue ERROR = ValidationIssue.of(FIELD_TOO_LARGE, 3);
    private static final ValidationIssue WARNING = ValidationIssue.of(NO_DATA_RECORDS, 1);

    @Test
    void validWithoutIssuesOrWithOnlyTheWarning() {
        assertThat(new ValidationResult(DATASET, VALID, List.of(), false).issues()).isEmpty();
        assertThat(new ValidationResult(DATASET, VALID, List.of(WARNING), false).issues()).containsExactly(WARNING);
    }

    @Test
    void validCannotContainAnError() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ValidationResult(DATASET, VALID, List.of(ERROR), false));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ValidationResult(DATASET, VALID, List.of(WARNING, ERROR), false));
    }

    @Test
    void invalidNeedsAtLeastOneError() {
        assertThatIllegalArgumentException().isThrownBy(() -> new ValidationResult(DATASET, INVALID, List.of(), false));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ValidationResult(DATASET, INVALID, List.of(WARNING), false));

        assertThat(new ValidationResult(DATASET, INVALID, List.of(ERROR), false).outcome()).isEqualTo(INVALID);
        assertThat(new ValidationResult(DATASET, INVALID, List.of(WARNING, ERROR), false).issues())
                .containsExactly(WARNING, ERROR);
    }

    @Test
    void csvDia10_onlyAnInvalidReportCanBeTruncated() {
        ValidationResult truncated = new ValidationResult(DATASET, INVALID, List.of(ERROR, ERROR), true);
        assertThat(truncated.issuesTruncated()).isTrue();

        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ValidationResult(DATASET, VALID, List.of(WARNING), true));
        assertThatIllegalArgumentException().isThrownBy(() -> new ValidationResult(DATASET, VALID, List.of(), true));
    }

    @Test
    void copiesTheIssuesSoTheCallerCannotChangeTheReport() {
        List<ValidationIssue> issues = new ArrayList<>(List.of(ERROR));
        ValidationResult result = new ValidationResult(DATASET, INVALID, issues, false);

        issues.clear();
        issues.add(WARNING);

        assertThat(result.issues()).containsExactly(ERROR);
        assertThatThrownBy(() -> result.issues().add(ValidationIssue.of(EMPTY_HEADER, 1)))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> result.issues().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void rejectsNulls() {
        assertThatNullPointerException().isThrownBy(() -> new ValidationResult(null, INVALID, List.of(ERROR), false));
        assertThatNullPointerException().isThrownBy(() -> new ValidationResult(DATASET, null, List.of(ERROR), false));
        assertThatNullPointerException().isThrownBy(() -> new ValidationResult(DATASET, INVALID, null, false));
        assertThatNullPointerException()
                .isThrownBy(() -> new ValidationResult(DATASET, INVALID, Arrays.asList(ERROR, null), false));
    }

    @Test
    void equalReportsAreEqual() {
        assertThat(new ValidationResult(DATASET, INVALID, List.of(ERROR), true))
                .isEqualTo(new ValidationResult(DATASET, INVALID, new ArrayList<>(List.of(ERROR)), true));
    }
}
