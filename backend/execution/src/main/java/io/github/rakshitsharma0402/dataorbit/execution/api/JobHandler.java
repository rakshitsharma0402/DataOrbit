package io.github.rakshitsharma0402.dataorbit.execution.api;

/**
 * Does the work of one {@link JobKind} (specification 01, section 3). The domain that owns the work
 * implements it (ingestion in M3, pipelines in M4, delivery in M5); the assembly gives every handler
 * to execution, so execution never depends on the domains it runs jobs for.
 */
public interface JobHandler {

    /** The kind this handler runs. */
    JobKind kind();

    /**
     * Runs one claimed attempt, outside any transaction. The handler never holds a transaction across
     * file I/O and stops only between stream chunks or transaction regions, never inside the finalize.
     * An unexpected exception is treated as an uncertain outcome (T9): execution cannot know what the
     * attempt left behind.
     */
    JobOutcome run(JobRun run);

    /**
     * Examines the evidence an attempt left: at startup for an attempt whose owner run is gone (the
     * ownership lock proves it), and when a review asks to retry a {@code RECOVERY_REQUIRED} job.
     * Never removes anything it cannot prove is its own unregistered output.
     *
     * @param job     the job as recorded
     * @param attempt the attempt to examine
     * @param attemptKey that attempt's key (see {@link JobRun#attemptKey()})
     */
    Reconciliation reconcile(JobView job, int attempt, java.util.UUID attemptKey);
}
