package io.github.rakshitsharma0402.dataorbit.workflow;

/**
 * Runs durable maintenance: staging cleanup after a committed outcome, and quarantine expiry
 * (handbook chapters 13 and 18).
 */
public interface MaintenanceService {

    /**
     * Takes over tasks an earlier run left RUNNING, then runs every task now due, in batches.
     *
     * @return what happened to each task this pass handled
     */
    MaintenanceReport runDue();
}
