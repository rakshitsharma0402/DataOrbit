package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.csv;

import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationIssueCode;
import java.io.IOException;

/**
 * The input itself breaks the dialect at a known line, found while reading characters rather than
 * while tokenizing. It is a validation finding, not a read failure: the validator turns it into an
 * issue. It extends {@link IOException} only because {@link java.io.Reader#read} can throw nothing
 * else; it is never thrown out of the validator.
 */
final class RejectedInput extends IOException {

    private final ValidationIssueCode code;
    private final long line;

    RejectedInput(ValidationIssueCode code, long line) {
        super(code + " at line " + line);
        this.code = code;
        this.line = line;
    }

    /** A finding, not a fault: no stack trace is needed. */
    @Override
    public synchronized Throwable fillInStackTrace() {
        return this;
    }

    ValidationIssueCode code() {
        return code;
    }

    long line() {
        return line;
    }
}
