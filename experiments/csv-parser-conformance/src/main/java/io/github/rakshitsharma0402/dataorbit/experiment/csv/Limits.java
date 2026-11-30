package io.github.rakshitsharma0402.dataorbit.experiment.csv;

/**
 * The four independent limits of handbook chapter 08. Field length counts decoded UTF-16 code units;
 * record length counts original UTF-8 source bytes. They are different units on purpose.
 */
public record Limits(int maxFieldUtf16Units, int maxRecordSourceBytes, int maxColumns, int maxIssues) {

    /** Handbook default: 1,000,000 UTF-16 code units per field. */
    public static final int DEFAULT_MAX_FIELD_UTF16_UNITS = 1_000_000;
    /** Handbook default: 4,194,304 (4 MiB, binary) source bytes per logical record. */
    public static final int DEFAULT_MAX_RECORD_SOURCE_BYTES = 4_194_304;
    public static final int DEFAULT_MAX_COLUMNS = 1_000;
    public static final int DEFAULT_MAX_ISSUES = 100;

    public static final Limits DEFAULTS = new Limits(
            DEFAULT_MAX_FIELD_UTF16_UNITS, DEFAULT_MAX_RECORD_SOURCE_BYTES, DEFAULT_MAX_COLUMNS, DEFAULT_MAX_ISSUES);

    public Limits {
        if (maxFieldUtf16Units <= 0 || maxRecordSourceBytes <= 0 || maxColumns <= 0 || maxIssues <= 0) {
            throw new IllegalArgumentException("limits must be positive");
        }
    }

    /** Parses overrides such as {@code "field=3"} or {@code "record=20;issues=3"}; {@code "default"} keeps all. */
    public static Limits parse(String spec) {
        int field = DEFAULT_MAX_FIELD_UTF16_UNITS;
        int record = DEFAULT_MAX_RECORD_SOURCE_BYTES;
        int columns = DEFAULT_MAX_COLUMNS;
        int issues = DEFAULT_MAX_ISSUES;
        if (!spec.equals("default")) {
            for (String part : spec.split(";")) {
                String[] kv = part.split("=");
                int value = Integer.parseInt(kv[1]);
                switch (kv[0]) {
                    case "field" -> field = value;
                    case "record" -> record = value;
                    case "columns" -> columns = value;
                    case "issues" -> issues = value;
                    default -> throw new IllegalArgumentException("unknown limit " + kv[0]);
                }
            }
        }
        return new Limits(field, record, columns, issues);
    }
}
