package io.github.rakshitsharma0402.dataorbit.web.application;

import io.github.rakshitsharma0402.dataorbit.kernel.api.InvalidRequestException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;

/** Reads {@code page} and {@code size} (specification 05, section 2.4): size 1 to 200, default 50. */
final class Paging {

    private Paging() {
    }

    static PageRequest of(Integer page, Integer size) {
        int number = page == null ? 0 : page;
        int items = size == null ? PageRequest.DEFAULT_SIZE : size;
        if (number < 0) {
            throw InvalidRequestException.field("page", "OUT_OF_RANGE", "page must be 0 or more.");
        }
        if (items < 1 || items > PageRequest.MAX_SIZE) {
            throw InvalidRequestException.field("size", "OUT_OF_RANGE",
                    "size must be between 1 and " + PageRequest.MAX_SIZE + ".");
        }
        return new PageRequest(number, items);
    }
}
