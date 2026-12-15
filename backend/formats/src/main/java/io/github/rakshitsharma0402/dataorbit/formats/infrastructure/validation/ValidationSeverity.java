package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation;

/**
 * How much an issue counts (handbook chapter 08). An {@link #ERROR} makes the file invalid; a
 * {@link #WARNING} never does on its own.
 */
public enum ValidationSeverity {
    ERROR,
    WARNING
}
