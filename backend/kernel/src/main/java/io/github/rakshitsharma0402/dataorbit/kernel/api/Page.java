package io.github.rakshitsharma0402.dataorbit.kernel.api;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * One page of results with its metadata (specification 05, section 2.4).
 *
 * @param items the items on this page
 * @param page  the page metadata
 * @param <T>   the item type
 */
public record Page<T>(List<T> items, Metadata page) {

    public Page {
        items = List.copyOf(items);
        Objects.requireNonNull(page, "page");
    }

    /** Builds a page from its items, the request and the total number of matching items. */
    public static <T> Page<T> of(List<T> items, PageRequest request, long totalItems) {
        if (totalItems < 0) {
            throw new IllegalArgumentException("totalItems must be 0 or more");
        }
        long totalPages = (totalItems + request.size() - 1) / request.size();
        return new Page<>(items, new Metadata(request.number(), request.size(), totalItems, totalPages));
    }

    /** The same page with each item converted. */
    public <R> Page<R> map(Function<? super T, ? extends R> mapper) {
        return new Page<>(items.stream().<R>map(mapper).toList(), page);
    }

    /**
     * Page metadata as the API returns it.
     *
     * @param number     the page number, from 0
     * @param size       the requested page size
     * @param totalItems the number of matching items on all pages
     * @param totalPages the number of pages
     */
    public record Metadata(int number, int size, long totalItems, long totalPages) {
    }
}
