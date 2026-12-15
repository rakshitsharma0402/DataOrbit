package io.github.rakshitsharma0402.dataorbit.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

/** UploadProperties, CsvValidationProperties and ClassificationProperties. */
class PolicySettingsTest {

    @Test
    void acceptsTheHandbookDefaults() {
        assertThat(new UploadProperties(250_000_000L).maxBytes()).isEqualTo(250_000_000L);
        assertThat(new CsvValidationProperties(1_000_000L, 4_194_304L, 1_000, 100).maxRecordBytes())
                .isEqualTo(4_194_304L);
        assertThat(new ClassificationProperties(10_000_000L, 100_000_000L).warmMaxBytes()).isEqualTo(100_000_000L);
    }

    @Test
    void acceptsTheSmallestValues() {
        new UploadProperties(1L);
        new CsvValidationProperties(1L, 1L, 1, 1);
        new ClassificationProperties(0L, 1L);
    }

    @Test
    void theUploadMaximumIsRequiredAndPositive() {
        assertRejected(() -> new UploadProperties(null), "dataorbit.ingestion.upload.max-bytes", "is required");
        assertRejected(() -> new UploadProperties(0L), "dataorbit.ingestion.upload.max-bytes", "must be positive");
        assertRejected(() -> new UploadProperties(-1L), "dataorbit.ingestion.upload.max-bytes", "must be positive");
    }

    @Test
    void everyCsvLimitIsRequiredAndPositive() {
        assertRejected(() -> new CsvValidationProperties(null, 1L, 1, 1),
                "dataorbit.formats.csv.max-field-utf16-code-units", "is required");
        assertRejected(() -> new CsvValidationProperties(0L, 1L, 1, 1),
                "dataorbit.formats.csv.max-field-utf16-code-units", "must be positive");
        assertRejected(() -> new CsvValidationProperties(1L, null, 1, 1),
                "dataorbit.formats.csv.max-record-bytes", "is required");
        assertRejected(() -> new CsvValidationProperties(1L, -5L, 1, 1),
                "dataorbit.formats.csv.max-record-bytes", "must be positive");
        assertRejected(() -> new CsvValidationProperties(1L, 1L, null, 1),
                "dataorbit.formats.csv.max-columns", "is required");
        assertRejected(() -> new CsvValidationProperties(1L, 1L, 0, 1),
                "dataorbit.formats.csv.max-columns", "must be positive");
        assertRejected(() -> new CsvValidationProperties(1L, 1L, 1, null),
                "dataorbit.formats.csv.max-reported-issues", "is required");
        assertRejected(() -> new CsvValidationProperties(1L, 1L, 1, -1),
                "dataorbit.formats.csv.max-reported-issues", "must be positive");
    }

    @Test
    void tierThresholdsAreRequiredAndOrdered() {
        assertRejected(() -> new ClassificationProperties(null, 100L),
                "dataorbit.storage.classification.hot-max-bytes", "is required");
        assertRejected(() -> new ClassificationProperties(-1L, 100L),
                "dataorbit.storage.classification.hot-max-bytes", "must not be negative");
        assertRejected(() -> new ClassificationProperties(10L, null),
                "dataorbit.storage.classification.warm-max-bytes", "is required");
        assertRejected(() -> new ClassificationProperties(10L, 10L),
                "dataorbit.storage.classification.warm-max-bytes", "must be greater than dataorbit.storage.classification.hot-max-bytes");
        assertRejected(() -> new ClassificationProperties(10L, 9L),
                "dataorbit.storage.classification.warm-max-bytes", "must be greater than dataorbit.storage.classification.hot-max-bytes");
    }

    @Test
    void messagesNeverEchoTheValue() {
        assertThatThrownBy(() -> new UploadProperties(-987_654_321L)).hasMessageNotContaining("987");
    }

    private static void assertRejected(ThrowingCallable call, String setting, String problem) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(InvalidStartupSettingException.class,
                        e -> assertThat(e.setting()).isEqualTo(setting))
                .hasMessage("Invalid startup setting '" + setting + "': " + problem);
    }
}
