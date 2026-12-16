package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * The completed, immutable report of validating one dataset's staged file (handbook chapters 08 and
 * 24).
 *
 * <p>The constructor rejects contradictory reports: a {@link ValidationOutcome#VALID} result has no
 * ERROR issue, an {@link ValidationOutcome#INVALID} result has at least one, and only an invalid
 * report can be truncated, because validation stops early only once the file is demonstrably
 * invalid. The issue list is copied, so later changes to the caller's list cannot reach the report.
 *
 * @param datasetId the dataset whose file was validated
 * @param outcome whether the file is a structurally valid CSV
 * @param issues the reported issues, without nulls; may be empty for a valid file
 * @param issuesTruncated {@code true} when the report budget was reached and further issues may
 *     exist
 */
public record ValidationResult(
        UUID datasetId, ValidationOutcome outcome, List<ValidationIssue> issues, boolean issuesTruncated) {

    public ValidationResult {
        Objects.requireNonNull(datasetId, "datasetId");
        Objects.requireNonNull(outcome, "outcome");
        issues = List.copyOf(Objects.requireNonNull(issues, "issues"));
        boolean hasError = issues.stream().anyMatch(issue -> issue.severity() == ValidationSeverity.ERROR);
        if (outcome == ValidationOutcome.VALID && hasError) {
            throw new IllegalArgumentException("a VALID result cannot contain an ERROR issue");
        }
        if (outcome == ValidationOutcome.INVALID && !hasError) {
            throw new IllegalArgumentException("an INVALID result needs at least one ERROR issue");
        }
        if (issuesTruncated && outcome != ValidationOutcome.INVALID) {
            throw new IllegalArgumentException("only an INVALID result can have truncated issues");
        }
    }
}
