package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation;

import java.io.IOException;

/**
 * Validates a staged file against the strict V1 CSV dialect (handbook chapter 08).
 *
 * <p>An implementation receives its {@link CsvValidationPolicy} once, at construction. It opens the
 * file through the Storage API, closes the stream on every outcome, and changes neither PostgreSQL
 * state nor the file.
 */
public interface FileValidator {

    /**
     * Validates the staged file named by the request.
     *
     * @return the completed report; an invalid CSV is a normal {@link ValidationOutcome#INVALID}
     *     result, not an exception
     * @throws IOException if the file cannot be read; this is an operational failure and never
     *     means the CSV is invalid
     */
    ValidationResult validate(ValidationRequest request) throws IOException;
}
