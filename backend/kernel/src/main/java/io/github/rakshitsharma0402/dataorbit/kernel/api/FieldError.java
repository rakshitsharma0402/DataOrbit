package io.github.rakshitsharma0402.dataorbit.kernel.api;

import java.util.Objects;

/**
 * One invalid field of a request (specification 05, section 4).
 *
 * @param field   the field name, or a JSON pointer for nested input
 * @param code    a stable code, for example {@code TOO_LONG} or {@code REQUIRED}
 * @param message a safe, human-readable sentence
 */
public record FieldError(String field, String code, String message) {

    public FieldError {
        Objects.requireNonNull(field, "field");
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(message, "message");
    }
}
