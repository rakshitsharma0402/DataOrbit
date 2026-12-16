package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation;

/**
 * Whether a file is a structurally valid analytical CSV (handbook chapter 08).
 *
 * <p>{@link #INVALID} is a normal, completed result: the file is quarantined and its job completes.
 * A failure to read the file is not an outcome; the validator raises it as an exception.
 */
public enum ValidationOutcome {
    VALID,
    INVALID
}
