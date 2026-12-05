package io.github.rakshitsharma0402.dataorbit.workflow;

/**
 * The outcome counts of one maintenance pass.
 *
 * @param completed tasks finished
 * @param retryPending tasks that failed for a transient reason and will run again later
 * @param blocked tasks stopped because the evidence was refused or ambiguous
 * @param conflicts tasks whose outcome could not be recorded because their claim or dataset changed
 */
public record MaintenanceReport(int completed, int retryPending, int blocked, int conflicts) {

    /** The number of tasks this pass handled. */
    public int total() {
        return completed + retryPending + blocked + conflicts;
    }
}
