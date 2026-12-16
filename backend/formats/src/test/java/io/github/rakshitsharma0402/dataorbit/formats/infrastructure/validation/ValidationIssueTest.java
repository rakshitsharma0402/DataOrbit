package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class ValidationIssueTest {

    @ParameterizedTest
    @EnumSource(ValidationIssueCode.class)
    void factoriesTakeSeverityAndMessageFromTheCode(ValidationIssueCode code) {
        ValidationIssue located = ValidationIssue.of(code, 7);
        ValidationIssue unlocated = ValidationIssue.of(code);

        assertThat(located).isEqualTo(new ValidationIssue(code, code.severity(), code.message(), 7L));
        assertThat(unlocated.severity()).isEqualTo(code.severity());
        assertThat(unlocated.message()).isEqualTo(code.message());
        assertThat(unlocated.lineNumber()).isNull();
    }

    @Test
    void severityMustMatchTheCode() {
        ValidationIssueCode code = ValidationIssueCode.NO_DATA_RECORDS;

        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ValidationIssue(code, ValidationSeverity.ERROR, code.message(), 1L));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ValidationIssue(
                        ValidationIssueCode.MALFORMED_CSV,
                        ValidationSeverity.WARNING,
                        ValidationIssueCode.MALFORMED_CSV.message(),
                        1L));
    }

    @Test
    void messageMustBeTheCodesFixedTextSoNoCellContentCanGetIn() {
        ValidationIssueCode code = ValidationIssueCode.DUPLICATE_HEADER;

        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ValidationIssue(code, code.severity(), "Header 'email' is repeated.", 1L))
                .withMessageNotContaining("email");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ValidationIssue(code, code.severity(), "", 1L));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ValidationIssue(
                        code, code.severity(), ValidationIssueCode.EMPTY_HEADER.message(), 1L));
    }

    @Test
    void lineNumberIsNullOrAtLeastOne() {
        assertThat(ValidationIssue.of(ValidationIssueCode.EMPTY_FILE).lineNumber()).isNull();
        assertThat(ValidationIssue.of(ValidationIssueCode.EMPTY_FILE, 1).lineNumber()).isEqualTo(1L);
        assertThat(ValidationIssue.of(ValidationIssueCode.EMPTY_FILE, Long.MAX_VALUE).lineNumber())
                .isEqualTo(Long.MAX_VALUE);
        assertThatIllegalArgumentException().isThrownBy(() -> ValidationIssue.of(ValidationIssueCode.EMPTY_FILE, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> ValidationIssue.of(ValidationIssueCode.EMPTY_FILE, -1));
    }

    @Test
    void rejectsNulls() {
        ValidationIssueCode code = ValidationIssueCode.EMPTY_FILE;

        assertThatNullPointerException().isThrownBy(() -> new ValidationIssue(null, code.severity(), code.message(), 1L));
        assertThatNullPointerException().isThrownBy(() -> new ValidationIssue(code, null, code.message(), 1L));
        assertThatNullPointerException().isThrownBy(() -> new ValidationIssue(code, code.severity(), null, 1L));
        assertThatNullPointerException().isThrownBy(() -> ValidationIssue.of(null));
        assertThatNullPointerException().isThrownBy(() -> ValidationIssue.of(null, 1));
    }
}
