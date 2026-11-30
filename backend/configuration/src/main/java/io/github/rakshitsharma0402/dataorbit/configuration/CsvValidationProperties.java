package io.github.rakshitsharma0402.dataorbit.configuration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The four CSV validation limits, bound once from {@code dataorbit.validation.*} (handbook chapters
 * 08 and 14). Each must be positive. They use different units on purpose and are never
 * interchangeable. The application turns them into the immutable {@code CsvValidationPolicy}, which
 * also checks the parser's own ceiling.
 *
 * @param maxFieldUtf16CodeUnits decoded UTF-16 code units in one field (default 1,000,000)
 * @param maxRecordBytes original UTF-8 source bytes in one logical record (default 4,194,304)
 * @param maxColumns parsed fields in one record (default 1,000)
 * @param maxReportedIssues issues kept in one report (default 100)
 */
@ConfigurationProperties(prefix = "dataorbit.validation")
public record CsvValidationProperties(
        Long maxFieldUtf16CodeUnits, Long maxRecordBytes, Integer maxColumns, Integer maxReportedIssues) {

    public static final String MAX_FIELD_UTF16_CODE_UNITS = "dataorbit.validation.max-field-utf16-code-units";
    static final String MAX_RECORD_BYTES = "dataorbit.validation.max-record-bytes";
    static final String MAX_COLUMNS = "dataorbit.validation.max-columns";
    static final String MAX_REPORTED_ISSUES = "dataorbit.validation.max-reported-issues";

    public CsvValidationProperties {
        NumericSetting.requirePositive(MAX_FIELD_UTF16_CODE_UNITS, maxFieldUtf16CodeUnits);
        NumericSetting.requirePositive(MAX_RECORD_BYTES, maxRecordBytes);
        NumericSetting.requirePositive(MAX_COLUMNS, maxColumns);
        NumericSetting.requirePositive(MAX_REPORTED_ISSUES, maxReportedIssues);
    }
}
