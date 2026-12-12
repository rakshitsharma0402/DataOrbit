package io.github.rakshitsharma0402.dataorbit.formats.api;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The completed result of checking one file against a format and its options. An invalid file is a
 * normal result, not an exception; a file that cannot be read is an {@link java.io.IOException}.
 * The issue list is bounded by the provider's limits.
 *
 * @param valid           whether no {@link IssueSeverity#ERROR} was found
 * @param issues          the reported issues, at most the provider's issue budget
 * @param issuesTruncated whether the budget was reached and more issues may exist
 * @param records         the data records read; for an invalid file, those read before it stopped
 * @param schema          the detected schema of a valid file; empty for an invalid one
 */
public record FormatReport(boolean valid, List<FormatIssue> issues, boolean issuesTruncated, long records,
        Optional<SchemaDescriptor> schema) {

    public FormatReport {
        issues = List.copyOf(Objects.requireNonNull(issues, "issues"));
        Objects.requireNonNull(schema, "schema");
        boolean hasError = issues.stream().anyMatch(issue -> issue.severity() == IssueSeverity.ERROR);
        if (valid == hasError) {
            throw new IllegalArgumentException("valid must be true exactly when there is no ERROR issue");
        }
        if (!valid && schema.isPresent()) {
            throw new IllegalArgumentException("an invalid file has no schema");
        }
        if (issuesTruncated && valid) {
            throw new IllegalArgumentException("only an invalid report can be truncated");
        }
        if (records < 0) {
            throw new IllegalArgumentException("records must not be negative");
        }
    }
}
