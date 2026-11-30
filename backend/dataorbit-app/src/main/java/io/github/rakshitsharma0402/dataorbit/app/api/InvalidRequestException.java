package io.github.rakshitsharma0402.dataorbit.app.api;

/** The request is malformed or has invalid fields: 400 INVALID_REQUEST. */
final class InvalidRequestException extends RuntimeException {

    InvalidRequestException(Throwable cause) {
        super("invalid request", cause);
    }

    InvalidRequestException() {
        super("invalid request");
    }
}
