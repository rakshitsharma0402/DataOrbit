package io.github.rakshitsharma0402.dataorbit.workflow;

/**
 * What one reconciliation pass did.
 *
 * @param uploadsMarked interrupted uploads marked RECOVERY_REQUIRED, every byte kept
 * @param jobsFailed interrupted jobs failed with no verified copy found; a manual retry may follow
 * @param jobsRecovered interrupted jobs whose verified copy was proven and whose outcome was committed
 * @param jobsBlocked interrupted jobs failed for review because the evidence could not be verified;
 *     every object kept and retry blocked
 * @param conflicts claims that changed under reconciliation and were left as they are
 */
public record ReconciliationReport(int uploadsMarked, int jobsFailed, int jobsRecovered, int jobsBlocked, int conflicts) {

    /** How many uploads and jobs the pass examined. */
    public int total() {
        return uploadsMarked + jobsFailed + jobsRecovered + jobsBlocked + conflicts;
    }
}
