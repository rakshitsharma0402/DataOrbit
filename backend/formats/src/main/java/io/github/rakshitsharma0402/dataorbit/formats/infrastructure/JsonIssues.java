package io.github.rakshitsharma0402.dataorbit.formats.infrastructure;

import io.github.rakshitsharma0402.dataorbit.formats.api.FormatIssue;
import io.github.rakshitsharma0402.dataorbit.formats.api.IssueSeverity;
import java.util.ArrayList;
import java.util.List;

/** The JSON and JSON Lines issue codes, each with a fixed, safe message, and a bounded collector. */
final class JsonIssues {

    enum Code {
        EMPTY_FILE(IssueSeverity.ERROR, "The file has no JSON content."),
        MALFORMED_JSON(IssueSeverity.ERROR, "The content is not valid UTF-8 JSON."),
        NOT_AN_ARRAY(IssueSeverity.ERROR, "A JSON file must hold one array of objects, or one object."),
        NOT_AN_OBJECT(IssueSeverity.ERROR, "A record is not a JSON object."),
        DUPLICATE_FIELD(IssueSeverity.ERROR, "An object repeats a field name."),
        FIELD_TOO_LARGE(IssueSeverity.ERROR, "A string, number or field name is longer than the configured limit."),
        RECORD_TOO_LARGE(IssueSeverity.ERROR, "A record is larger than the configured limit."),
        TOO_DEEPLY_NESTED(IssueSeverity.ERROR, "Objects and arrays are nested deeper than the configured limit."),
        TOO_MANY_FIELDS(IssueSeverity.ERROR, "The records have more distinct field names than the configured limit."),
        TRAILING_CONTENT(IssueSeverity.ERROR, "There is content after the end of the JSON value."),
        NO_DATA_RECORDS(IssueSeverity.WARNING, "The file has no records.");

        final IssueSeverity severity;
        final String message;

        Code(IssueSeverity severity, String message) {
            this.severity = severity;
            this.message = message;
        }

        FormatIssue at(Long line) {
            return new FormatIssue(name(), severity, message, line);
        }
    }

    private final int budget;
    private final List<FormatIssue> issues = new ArrayList<>();
    private boolean truncated;
    private boolean error;

    JsonIssues(int budget) {
        this.budget = budget;
    }

    void add(Code code, Long line) {
        error |= code.severity == IssueSeverity.ERROR;
        if (issues.size() < budget) {
            issues.add(code.at(line));
        } else {
            truncated = true;
        }
    }

    /** Whether the budget is spent; reading stops, and the report is truncated if input remains. */
    boolean full() {
        return issues.size() >= budget;
    }

    void markTruncated() {
        truncated = true;
    }

    boolean hasError() {
        return error;
    }

    List<FormatIssue> list() {
        return issues;
    }

    boolean truncated() {
        return truncated && error;
    }
}
