package io.github.rakshitsharma0402.dataorbit.kernel.api;

/**
 * One page of a list: page {@code number} from 0, {@code size} items per page (specification 05,
 * section 2.4). The size is at most {@value #MAX_SIZE}.
 *
 * @param number the page number, from 0
 * @param size   items per page, 1 to {@value #MAX_SIZE}
 */
public record PageRequest(int number, int size) {

    /** Items per page when the request does not say. */
    public static final int DEFAULT_SIZE = 50;

    /** The largest page a client may ask for. */
    public static final int MAX_SIZE = 200;

    public PageRequest {
        if (number < 0) {
            throw new IllegalArgumentException("page must be 0 or more");
        }
        if (size < 1 || size > MAX_SIZE) {
            throw new IllegalArgumentException("size must be between 1 and " + MAX_SIZE);
        }
    }

    /** The first page with the default size. */
    public static PageRequest first() {
        return new PageRequest(0, DEFAULT_SIZE);
    }

    /** The row offset of this page, for SQL {@code OFFSET}. */
    public long offset() {
        return (long) number * size;
    }
}
