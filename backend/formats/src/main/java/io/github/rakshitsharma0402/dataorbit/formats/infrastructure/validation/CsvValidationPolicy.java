package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation;

/**
 * The immutable CSV limits a validator enforces (handbook chapters 08 and 14).
 *
 * <p>The application builds one policy at startup and injects it; the validator never reads
 * configuration itself. The four limits use different units on purpose and are never
 * interchangeable:
 *
 * <ul>
 *   <li>{@code maxFieldUtf16CodeUnits}: decoded Java {@code char} units in one field, without
 *       trimming or normalization;
 *   <li>{@code maxRecordBytes}: original UTF-8 <em>source</em> bytes of one logical record,
 *       counting fields, commas, quotes, doubled quotes and quoted line endings, but not the final
 *       record separator or the file's BOM;
 *   <li>{@code maxColumns}: parsed fields in one record, including empty and trailing empty fields;
 *   <li>{@code maxReportedIssues}: issues kept in one report.
 * </ul>
 *
 * <p>Every limit must be positive. Upper ceilings depend on the parser and are checked by the
 * validator that receives the policy (ADR-0004).
 *
 * @param maxFieldUtf16CodeUnits the field limit, in UTF-16 code units
 * @param maxRecordBytes the logical record limit, in UTF-8 source bytes
 * @param maxColumns the limit on fields per record
 * @param maxReportedIssues the issue report budget
 */
public record CsvValidationPolicy(
        long maxFieldUtf16CodeUnits, long maxRecordBytes, int maxColumns, int maxReportedIssues) {

    /** Handbook default field limit: one million decoded UTF-16 code units. */
    public static final long DEFAULT_MAX_FIELD_UTF16_CODE_UNITS = 1_000_000L;

    /**
     * Handbook default record limit: 4 MiB of UTF-8 source bytes, binary (4 × 1,048,576 =
     * 4,194,304). Not 4 MB decimal, and not UTF-16 units.
     */
    public static final long DEFAULT_MAX_RECORD_SOURCE_BYTES = 4L * 1024 * 1024;

    /** Handbook default limit on parsed fields per record. */
    public static final int DEFAULT_MAX_COLUMNS = 1_000;

    /** Handbook default issue report budget. */
    public static final int DEFAULT_MAX_REPORTED_ISSUES = 100;

    /** The four handbook defaults. */
    public static final CsvValidationPolicy DEFAULTS = new CsvValidationPolicy(
            DEFAULT_MAX_FIELD_UTF16_CODE_UNITS,
            DEFAULT_MAX_RECORD_SOURCE_BYTES,
            DEFAULT_MAX_COLUMNS,
            DEFAULT_MAX_REPORTED_ISSUES);

    public CsvValidationPolicy {
        requirePositive(maxFieldUtf16CodeUnits, "maxFieldUtf16CodeUnits");
        requirePositive(maxRecordBytes, "maxRecordBytes");
        requirePositive(maxColumns, "maxColumns");
        requirePositive(maxReportedIssues, "maxReportedIssues");
    }

    private static void requirePositive(long value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive, was " + value);
        }
    }
}
