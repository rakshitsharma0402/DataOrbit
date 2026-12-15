package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation;

import java.util.Objects;

/**
 * One diagnostic in a validation report (handbook chapter 08).
 *
 * <p>The severity and message are fixed by the code: the constructor rejects any other value, so an
 * issue can never be mislabelled or carry CSV cell content. Use {@link #of(ValidationIssueCode,
 * long)} or {@link #of(ValidationIssueCode)} to build one.
 *
 * @param code what was found
 * @param severity must equal {@code code.severity()}
 * @param message must equal {@code code.message()}
 * @param lineNumber the one-based physical line where the offending logical record begins, or
 *     {@code null} when no trustworthy position can be established
 */
public record ValidationIssue(ValidationIssueCode code, ValidationSeverity severity, String message, Long lineNumber) {

    public ValidationIssue {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(message, "message");
        if (severity != code.severity()) {
            throw new IllegalArgumentException(code + " has severity " + code.severity() + ", not " + severity);
        }
        if (!message.equals(code.message())) {
            throw new IllegalArgumentException("message must be the fixed message of " + code);
        }
        if (lineNumber != null && lineNumber < 1) {
            throw new IllegalArgumentException("lineNumber must be at least 1 when present");
        }
    }

    /** An issue located at the one-based physical line where the offending record begins. */
    public static ValidationIssue of(ValidationIssueCode code, long lineNumber) {
        Objects.requireNonNull(code, "code");
        return new ValidationIssue(code, code.severity(), code.message(), lineNumber);
    }

    /** An issue without a trustworthy position. */
    public static ValidationIssue of(ValidationIssueCode code) {
        Objects.requireNonNull(code, "code");
        return new ValidationIssue(code, code.severity(), code.message(), null);
    }
}
