package io.github.rakshitsharma0402.dataorbit.status;

/**
 * A bounded page of a history or inventory read (handbook chapters 12 and 15).
 *
 * @param page the zero-based page number
 * @param size items per page, from 1 to {@link #MAX_SIZE}
 */
public record PageRequest(int page, int size) {

    /** The default page size. */
    public static final int DEFAULT_SIZE = 20;

    /** The largest page a client may ask for. */
    public static final int MAX_SIZE = 100;

    public PageRequest {
        if (page < 0) {
            throw new IllegalArgumentException("page must not be negative");
        }
        if (size < 1 || size > MAX_SIZE) {
            throw new IllegalArgumentException("size must be from 1 to " + MAX_SIZE);
        }
    }

    /** The number of items before this page. */
    public long offset() {
        return (long) page * size;
    }
}
