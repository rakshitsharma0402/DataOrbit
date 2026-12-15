package io.github.rakshitsharma0402.dataorbit.governance.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.Page;
import java.util.List;
import java.util.Objects;

/**
 * A page of audit records, newest first.
 *
 * @param items        the records
 * @param page         the paging metadata
 * @param nextSequence the {@code afterSequence} that returns only records added after this read:
 *                     the largest sequence matching the filter, or the filter's own
 *                     {@code afterSequence} when none does
 */
public record AuditPage(List<AuditEntry> items, Page.Metadata page, long nextSequence) {

    public AuditPage {
        items = List.copyOf(items);
        Objects.requireNonNull(page, "page");
    }
}
