package io.github.rakshitsharma0402.dataorbit.execution.api;

/** The states of a maintenance task, kept from V1 (specification 04, section 7), plus {@code CLOSED}. */
public enum TaskState {
    PENDING,
    RUNNING,
    RETRY_PENDING,
    BLOCKED,
    COMPLETED,
    /** A blocked task ended by a confirmed review action; its bytes were left as they were (M3). */
    CLOSED
}
