package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.csv;

import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationIssue;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationIssueCode;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The rules over whole records that no CSV parser provides (handbook chapter 08): the first
 * non-blank record is the header, whose names must be nonempty and unique by {@link HeaderKeys};
 * every later record must have the header's field count; at the end, a file without a header is
 * EMPTY_FILE and a valid header without data is NO_DATA_RECORDS.
 */
final class RecordRules {

    private final IssueCollector issues;
    private final RecordObserver observer;
    private int headerCount = -1;
    private boolean headerValid;
    private long dataRecords;

    RecordRules(IssueCollector issues, RecordObserver observer) {
        this.issues = issues;
        this.observer = observer;
    }

    /** Whether the next record's field values are needed. */
    boolean wantsFields() {
        return headerCount < 0 || observer != null;
    }

    void accept(StrictCsvHandler.Parsed record) {
        if (record.blank()) {
            return;
        }
        if (observer != null) {
            observer.record(record.line(), record.fields());
        }
        if (headerCount < 0) {
            header(record.line(), record.fieldCount(), record.fields());
            return;
        }
        dataRecords++;
        if (record.fieldCount() != headerCount) {
            issues.add(ValidationIssue.of(ValidationIssueCode.INCONSISTENT_COLUMNS, record.line()));
        }
    }

    private void header(long line, int fieldCount, List<String> names) {
        headerCount = fieldCount;
        boolean valid = true;
        Set<String> seen = new HashSet<>();
        for (String name : names) {
            String key = HeaderKeys.comparisonKey(name);
            if (key.isEmpty()) {
                issues.add(ValidationIssue.of(ValidationIssueCode.EMPTY_HEADER, line));
                valid = false;
            } else if (!seen.add(key)) {
                issues.add(ValidationIssue.of(ValidationIssueCode.DUPLICATE_HEADER, line));
                valid = false;
            }
        }
        headerValid = valid;
    }

    /** Adds the end-of-file findings, unless an ERROR is already known. */
    void finish() {
        if (issues.hasError()) {
            return;
        }
        if (headerCount < 0) {
            issues.add(ValidationIssue.of(ValidationIssueCode.EMPTY_FILE));
        } else if (dataRecords == 0 && headerValid) {
            issues.add(ValidationIssue.of(ValidationIssueCode.NO_DATA_RECORDS));
        }
    }
}
