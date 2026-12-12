package io.github.rakshitsharma0402.dataorbit.execution.api;

/**
 * Does the work of one {@link TaskType} (specification 02, section 2.8). The domain that owns the
 * work implements it; the assembly hands every handler to execution, so execution never depends on
 * the domains it runs tasks for.
 *
 * <p>Execution calls {@link #handle} outside any transaction, after claiming the task in a short,
 * fenced transaction. The handler does its external work (verified storage removal) and returns an
 * outcome; it must not hold a transaction across file I/O.
 */
public interface TaskHandler {

    /** The task type this handler runs. */
    TaskType type();

    /**
     * Runs one claimed task.
     *
     * @param task the claimed task
     * @return what happened; an unexpected exception is treated as a transient failure
     */
    TaskOutcome handle(MaintenanceTask task);
}
