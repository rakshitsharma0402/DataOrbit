package io.github.rakshitsharma0402.dataorbit.execution.api;

/** Why a running attempt was asked to stop at its next safe point (specification 04, section 6). */
public enum StopReason {
    /** A user cancelled the job. */
    CANCELLED,
    /** The attempt's deadline passed. */
    TIMED_OUT,
    /** The application is shutting down. */
    SHUTDOWN
}
