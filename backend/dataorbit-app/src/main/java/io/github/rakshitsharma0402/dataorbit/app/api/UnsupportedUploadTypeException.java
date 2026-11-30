package io.github.rakshitsharma0402.dataorbit.app.api;

/** Upload content that is not {@code text/csv}: 415 UNSUPPORTED_MEDIA_TYPE (decision BG). */
final class UnsupportedUploadTypeException extends RuntimeException {

    UnsupportedUploadTypeException() {
        super("upload content must be text/csv");
    }
}
