package io.github.rakshitsharma0402.dataorbit.execution.api;

/** The states of a maintenance task, kept from V1 (specification 04, section 7). */
public enum TaskState {
    PENDING,
    RUNNING,
    RETRY_PENDING,
    BLOCKED,
    COMPLETED
}
