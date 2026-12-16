package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CsvValidationPolicyTest {

    @Test
    void defaultsAreTheHandbookValues() {
        assertThat(CsvValidationPolicy.DEFAULTS)
                .isEqualTo(new CsvValidationPolicy(1_000_000L, 4_194_304L, 1_000, 100));
    }

    @Test
    void theRecordDefaultIsFourBinaryMebibytesOfSourceBytes() {
        assertThat(CsvValidationPolicy.DEFAULT_MAX_RECORD_SOURCE_BYTES)
                .isEqualTo(4_194_304L)
                .isEqualTo(4L * 1_048_576)
                .isNotEqualTo(4_000_000L);
        assertThat(CsvValidationPolicy.DEFAULT_MAX_FIELD_UTF16_CODE_UNITS)
                .isNotEqualTo(CsvValidationPolicy.DEFAULT_MAX_RECORD_SOURCE_BYTES);
    }

    @Test
    void acceptsTheSmallestLimits() {
        CsvValidationPolicy smallest = new CsvValidationPolicy(1, 1, 1, 1);

        assertThat(smallest.maxFieldUtf16CodeUnits()).isEqualTo(1);
        assertThat(smallest.maxRecordBytes()).isEqualTo(1);
        assertThat(smallest.maxColumns()).isEqualTo(1);
        assertThat(smallest.maxReportedIssues()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1, Long.MIN_VALUE})
    void rejectsANonPositiveFieldOrRecordLimit(long value) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new CsvValidationPolicy(value, 4_194_304L, 1_000, 100))
                .withMessageContaining("maxFieldUtf16CodeUnits");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new CsvValidationPolicy(1_000_000L, value, 1_000, 100))
                .withMessageContaining("maxRecordBytes");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, Integer.MIN_VALUE})
    void rejectsANonPositiveColumnOrIssueLimit(int value) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new CsvValidationPolicy(1_000_000L, 4_194_304L, value, 100))
                .withMessageContaining("maxColumns");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new CsvValidationPolicy(1_000_000L, 4_194_304L, 1_000, value))
                .withMessageContaining("maxReportedIssues");
    }
}
