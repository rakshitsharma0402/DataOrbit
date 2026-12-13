package io.github.rakshitsharma0402.dataorbit.pipelines.api;

/**
 * The state of one node in one run. Descriptive only: the run's state is its job's state
 * (specification 04), and outputs become visible only when the job succeeds.
 */
public enum StepState {
    /** Not started yet. */
    PENDING,
    /** Running, possibly after a failed node attempt. */
    RUNNING,
    /** Finished. */
    SUCCEEDED,
    /** Failed after its last node attempt, or a blocking quality check failed. */
    FAILED,
    /** Not run because an earlier node failed or the run stopped. */
    SKIPPED,
    /** Stopped by a cancel, a timeout of the run or a shutdown. */
    CANCELLED,
    /** Running when the application stopped; found by reconciliation after the restart. */
    INTERRUPTED
}
