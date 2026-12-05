package io.github.rakshitsharma0402.dataorbit.workflow;

/**
 * Startup reconciliation (handbook chapters 11 and 18): examines, once, every upload and processing
 * job that an earlier run left unfinished, from what PostgreSQL proves and what Storage inspection
 * shows. It never reruns validation, classification or a copy, and it never deletes anything.
 *
 * <p>Maintenance tasks an earlier run left RUNNING are examined by {@link MaintenanceService}, which
 * takes them over on its first pass and checks the recorded removal intent (MNT-02).
 */
public interface ReconciliationService {

    /**
     * Reconciles everything an earlier run left unfinished. Must run after runtime ownership is held
     * and before Execute, retry or maintenance can start.
     */
    ReconciliationReport reconcile();
}
