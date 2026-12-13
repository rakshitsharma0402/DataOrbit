package io.github.rakshitsharma0402.dataorbit.execution.api;

/** The states of one attempt of a job (specification 04, section 4). */
public enum AttemptState {
    RUNNING,
    SUCCEEDED,
    FAILED,
    TIMED_OUT,
    CANCELLED,
    /** Set by startup reconciliation for an attempt whose owner run is gone. */
    INTERRUPTED
}
