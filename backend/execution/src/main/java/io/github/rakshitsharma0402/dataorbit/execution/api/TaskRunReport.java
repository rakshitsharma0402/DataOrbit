package io.github.rakshitsharma0402.dataorbit.execution.api;

/**
 * What one maintenance pass did.
 *
 * @param completed     tasks completed
 * @param retryPending  tasks that will run again later
 * @param blocked       tasks that wait for review
 * @param conflicts     tasks another run claimed or changed first
 */
public record TaskRunReport(int completed, int retryPending, int blocked, int conflicts) {

    /** All tasks this pass touched. */
    public int total() {
        return completed + retryPending + blocked + conflicts;
    }
}
