package io.github.rakshitsharma0402.dataorbit.formats.api;

import java.util.Objects;

/** A reader met content that does not match its format; carries the issue, never file content. */
public class FormatException extends RuntimeException {

    private final transient FormatIssue issue;

    public FormatException(FormatIssue issue) {
        super(Objects.requireNonNull(issue, "issue").code(), null, false, false);
        this.issue = issue;
    }

    public FormatIssue issue() {
        return issue;
    }
}
