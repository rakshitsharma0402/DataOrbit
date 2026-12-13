package io.github.rakshitsharma0402.dataorbit.quality.api;

/**
 * The outcome of a rule or a report. A failing rule is a result, never a failed job: a report is
 * {@code FAILED} when an {@code ERROR} rule failed, and {@code ERROR} when a rule could not be evaluated
 * (an unknown column, more distinct values than the memory budget allows).
 */
public enum QualityOutcome {
    PASSED,
    FAILED,
    ERROR
}
