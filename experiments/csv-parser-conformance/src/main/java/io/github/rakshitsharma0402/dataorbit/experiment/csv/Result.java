package io.github.rakshitsharma0402.dataorbit.experiment.csv;

import java.util.List;

/** A completed validation report. VALID has no ERROR; INVALID has at least one. */
public record Result(boolean valid, List<Issue> issues, boolean truncated) {

    public Result {
        issues = List.copyOf(issues);
        boolean hasError = issues.stream().anyMatch(i -> i.code().isError());
        if (valid == hasError) {
            throw new IllegalArgumentException("outcome contradicts issues: " + issues);
        }
    }

    @Override
    public String toString() {
        return (valid ? "VALID" : "INVALID") + " " + issues + (truncated ? " truncated" : "");
    }
}
