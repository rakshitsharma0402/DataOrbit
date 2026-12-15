package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.csv;

import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationIssue;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationOutcome;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationResult;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationSeverity;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The bounded issue report with error priority (handbook chapter 08, CSV-DIA-10).
 *
 * <p>Issues are kept in the order found until the budget is full. Then an ERROR displaces a kept
 * WARNING; any other further issue is dropped. Either way the report is marked truncated, because a
 * finding is missing from it, and scanning stops: the file is already demonstrably invalid. A fatal
 * issue (encoding, syntax, size) also stops scanning, without truncating the report.
 */
final class IssueCollector {

    private final int budget;
    private final List<ValidationIssue> issues = new ArrayList<>();
    private boolean truncated;
    private boolean stopped;

    IssueCollector(int budget) {
        if (budget < 1) {
            throw new IllegalArgumentException("budget must be positive");
        }
        this.budget = budget;
    }

    /** Records an issue; scanning may continue unless the budget overflowed. */
    void add(ValidationIssue issue) {
        if (issues.size() < budget) {
            issues.add(issue);
            return;
        }
        if (issue.severity() == ValidationSeverity.ERROR) {
            for (int i = 0; i < issues.size(); i++) {
                if (issues.get(i).severity() == ValidationSeverity.WARNING) {
                    issues.remove(i);
                    issues.add(issue);
                    truncated = true;
                    return;
                }
            }
        }
        truncated = true;
        stopped = true;
    }

    /** Records a fatal issue; scanning stops. */
    void fatal(ValidationIssue issue) {
        add(issue);
        stopped = true;
    }

    boolean stopped() {
        return stopped;
    }

    boolean hasError() {
        return issues.stream().anyMatch(issue -> issue.severity() == ValidationSeverity.ERROR);
    }

    /** The completed report: INVALID exactly when an ERROR was kept. */
    ValidationResult result(UUID datasetId) {
        ValidationOutcome outcome = hasError() ? ValidationOutcome.INVALID : ValidationOutcome.VALID;
        return new ValidationResult(datasetId, outcome, issues, truncated);
    }
}
