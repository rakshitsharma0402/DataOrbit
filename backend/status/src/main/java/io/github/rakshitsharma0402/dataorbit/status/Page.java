package io.github.rakshitsharma0402.dataorbit.status;

import java.util.List;
import java.util.Objects;

/**
 * One page of items with explicit pagination metadata.
 *
 * @param items the items on this page, at most {@code size}
 * @param page the zero-based page number
 * @param size the requested page size
 * @param totalItems the number of items on all pages
 * @param <T> the item type
 */
public record Page<T>(List<T> items, int page, int size, long totalItems) {

    public Page {
        items = List.copyOf(Objects.requireNonNull(items, "items"));
        if (items.size() > size) {
            throw new IllegalArgumentException("a page cannot hold more items than its size");
        }
        if (totalItems < 0) {
            throw new IllegalArgumentException("totalItems must not be negative");
        }
    }

    /** The number of pages; 0 when there are no items. */
    public long totalPages() {
        return (totalItems + size - 1) / size;
    }
}
