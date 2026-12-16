package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation;

/**
 * The ten diagnostic codes of the V1 CSV dialect (handbook chapter 08), each with its fixed severity
 * and one fixed, safe message.
 *
 * <p>The message is the only text an issue can carry. It describes the rule that was broken and
 * never contains file content, so a report can be shown or logged without leaking CSV cells.
 */
public enum ValidationIssueCode {
    EMPTY_FILE(ValidationSeverity.ERROR, "The file has no header or other CSV content."),
    INVALID_ENCODING(ValidationSeverity.ERROR, "The file is not valid UTF-8."),
    MALFORMED_CSV(ValidationSeverity.ERROR, "A record has invalid quoting or broken CSV syntax."),
    EMPTY_HEADER(ValidationSeverity.ERROR, "A header name is empty."),
    DUPLICATE_HEADER(ValidationSeverity.ERROR, "A header name is repeated, ignoring case and Unicode normalization."),
    INCONSISTENT_COLUMNS(ValidationSeverity.ERROR, "A data record has a different number of fields than the header."),
    FIELD_TOO_LARGE(ValidationSeverity.ERROR, "A field is longer than the configured limit."),
    RECORD_TOO_LARGE(ValidationSeverity.ERROR, "A record is larger than the configured limit."),
    TOO_MANY_COLUMNS(ValidationSeverity.ERROR, "A record has more fields than the configured limit."),
    NO_DATA_RECORDS(ValidationSeverity.WARNING, "The file has a valid header but no data records.");

    private final ValidationSeverity severity;
    private final String message;

    ValidationIssueCode(ValidationSeverity severity, String message) {
        this.severity = severity;
        this.message = message;
    }

    /** The severity every issue with this code has. */
    public ValidationSeverity severity() {
        return severity;
    }

    /** The fixed, safe message every issue with this code carries. */
    public String message() {
        return message;
    }
}
