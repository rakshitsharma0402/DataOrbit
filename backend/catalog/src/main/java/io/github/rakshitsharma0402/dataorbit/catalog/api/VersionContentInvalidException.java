package io.github.rakshitsharma0402.dataorbit.catalog.api;

import io.github.rakshitsharma0402.dataorbit.formats.api.FormatIssue;
import java.util.List;

/** Uploaded content did not match its format and options; carries the bounded issue list, no content. */
public class VersionContentInvalidException extends CatalogException {

    private static final long serialVersionUID = 1L;

    private final transient List<FormatIssue> issues;
    private final boolean issuesTruncated;

    public VersionContentInvalidException(List<FormatIssue> issues, boolean issuesTruncated) {
        super(CatalogErrors.CONTENT_INVALID, "The content does not match its declared format.", null);
        this.issues = List.copyOf(issues);
        this.issuesTruncated = issuesTruncated;
    }

    public List<FormatIssue> issues() {
        return issues;
    }

    public boolean issuesTruncated() {
        return issuesTruncated;
    }
}
