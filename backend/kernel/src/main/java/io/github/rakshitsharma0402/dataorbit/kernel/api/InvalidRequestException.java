package io.github.rakshitsharma0402.dataorbit.kernel.api;

import java.util.List;

/** A request with invalid fields ({@code 400 INVALID_REQUEST} with {@code fieldErrors}). */
public final class InvalidRequestException extends DataOrbitException {

    private final transient List<FieldError> fieldErrors;

    public InvalidRequestException(String safeDetail, List<FieldError> fieldErrors) {
        super(KernelErrors.INVALID_REQUEST, safeDetail, null);
        this.fieldErrors = List.copyOf(fieldErrors);
    }

    /** A request with one invalid field. */
    public static InvalidRequestException field(String field, String code, String message) {
        return new InvalidRequestException(message, List.of(new FieldError(field, code, message)));
    }

    /** The invalid fields. */
    public List<FieldError> fieldErrors() {
        return fieldErrors;
    }
}
