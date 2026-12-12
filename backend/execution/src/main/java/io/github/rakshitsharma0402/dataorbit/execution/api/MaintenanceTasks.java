package io.github.rakshitsharma0402.dataorbit.execution.api;

/** Runs the due maintenance tasks of v2 (specification 04, section 7). */
public interface MaintenanceTasks {

    /**
     * Marks tasks that a previous application run left {@code RUNNING} as {@code BLOCKED}: their
     * owner is gone and their outcome is unknown, so nothing is assumed (V1 rule).
     *
     * @return how many tasks were blocked
     */
    int blockAbandoned();

    /** Claims and runs every task that is due now, one at a time. */
    TaskRunReport runDue();
}
