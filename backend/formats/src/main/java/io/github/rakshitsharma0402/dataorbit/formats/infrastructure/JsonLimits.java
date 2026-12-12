package io.github.rakshitsharma0402.dataorbit.formats.infrastructure;

/**
 * The limits of the JSON and JSON Lines providers, enforced while tokens stream, so memory stays
 * bounded whatever the file size. The defaults match the CSV limits where they correspond.
 *
 * @param maxRecordBytes    UTF-8 bytes of one record (one array element or one line); 4 MiB binary by default
 * @param maxStringChars    characters of one string value or field name
 * @param maxNestingDepth   nesting of objects and arrays, the top level included
 * @param maxFields         distinct top-level field names over the whole file
 * @param maxReportedIssues issues kept in one report
 */
public record JsonLimits(long maxRecordBytes, int maxStringChars, int maxNestingDepth, int maxFields,
        int maxReportedIssues) {

    /** 4 MiB (4 × 1,048,576 bytes), 1,000,000 characters, depth 64, 1,000 fields, 100 issues. */
    public static final JsonLimits DEFAULTS = new JsonLimits(4L * 1024 * 1024, 1_000_000, 64, 1_000, 100);

    public JsonLimits {
        if (maxRecordBytes <= 0 || maxRecordBytes > Integer.MAX_VALUE - 8 || maxStringChars <= 0
                || maxNestingDepth < 2 || maxFields <= 0 || maxReportedIssues <= 0) {
            throw new IllegalArgumentException("JSON limits must be positive (depth at least 2)");
        }
    }
}
