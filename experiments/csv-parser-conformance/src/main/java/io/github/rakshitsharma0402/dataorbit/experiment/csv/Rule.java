package io.github.rakshitsharma0402.dataorbit.experiment.csv;

/** The dialect rules a fixture exercises; each candidate declares who enforces each one. */
public enum Rule {
    ENCODING,
    BOM,
    LINE_SEPARATORS,
    LINE_NUMBERS,
    BLANK_LINES,
    QUOTED_FIELDS,
    QUOTE_CLOSING,
    QUOTE_IN_UNQUOTED_FIELD,
    HEADER_KEYS,
    COLUMN_COUNT,
    FIELD_LIMIT,
    RECORD_LIMIT,
    COLUMN_LIMIT,
    ISSUE_BUDGET,
    READ_FAILURE
}
