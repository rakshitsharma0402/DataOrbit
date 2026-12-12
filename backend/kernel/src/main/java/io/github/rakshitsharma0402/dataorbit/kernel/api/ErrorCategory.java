package io.github.rakshitsharma0402.dataorbit.kernel.api;

/**
 * The kind of failure an {@link ErrorCode} describes. The web layer maps each category to its HTTP
 * status (specification 05, section 2.2), so domains never deal with HTTP.
 */
public enum ErrorCategory {
    INVALID_REQUEST,
    UNAUTHENTICATED,
    FORBIDDEN,
    NOT_FOUND,
    CONFLICT,
    GONE,
    PRECONDITION_REQUIRED,
    TOO_LARGE,
    UNSUPPORTED_MEDIA_TYPE,
    UNPROCESSABLE,
    RATE_LIMITED,
    INTERNAL,
    UNAVAILABLE
}
