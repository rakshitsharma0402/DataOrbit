package io.github.rakshitsharma0402.dataorbit.quality.api;

/** The rule types of specification 03, section 3.8 (book 5.6 categories in brackets). */
public enum RuleType {
    /** Every value of the column is present and not empty (completeness). */
    NOT_NULL,
    /** No two non-empty values of the column are equal (uniqueness). */
    UNIQUE,
    /** Every non-empty value is a number within {@code min} and {@code max}, inclusive (accuracy). */
    RANGE,
    /** Every non-empty value matches the regular expression {@code pattern} in full (validity). */
    PATTERN,
    /** Every non-empty value is one of {@code values} (validity). */
    ALLOWED_VALUES,
    /** The number of records is within {@code min} and {@code max}, inclusive (volume). No column. */
    ROW_COUNT
}
