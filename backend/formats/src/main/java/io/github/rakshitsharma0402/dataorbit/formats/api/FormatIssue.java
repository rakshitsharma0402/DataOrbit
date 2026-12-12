package io.github.rakshitsharma0402.dataorbit.formats.api;

import java.util.Objects;

/**
 * One finding of a format check. The message is fixed per code and never contains file content.
 *
 * @param code       a stable code, such as {@code INCONSISTENT_COLUMNS} or {@code MALFORMED_JSON}
 * @param severity   whether it makes the file invalid
 * @param message    the fixed, safe message of the code
 * @param lineNumber the one-based line where the offending record begins, or {@code null}
 */
public record FormatIssue(String code, IssueSeverity severity, String message, Long lineNumber) {

    public FormatIssue {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(message, "message");
        if (lineNumber != null && lineNumber < 1) {
            throw new IllegalArgumentException("lineNumber must be at least 1 when present");
        }
    }
}
