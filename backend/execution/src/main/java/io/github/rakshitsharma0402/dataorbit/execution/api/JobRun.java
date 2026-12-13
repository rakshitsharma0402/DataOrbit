package io.github.rakshitsharma0402.dataorbit.execution.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import java.util.Optional;
import java.util.UUID;

/**
 * One claimed attempt as its {@link JobHandler} sees it. Execution created it in the short claim
 * transaction (T2); the handler does its external work outside any transaction and checks
 * {@link #stopRequested()} between stream chunks and between its transaction regions.
 */
public interface JobRun {

    /** The job as it was when the attempt was claimed. */
    JobView job();

    /** The attempt number, from 1. */
    int attempt();

    /**
     * A UUID that names this attempt and nothing else, derived from the job and attempt number. Put it
     * into the keys of the attempt's outputs (ADR-0003, generalized), so a retry never overwrites an
     * earlier attempt's output and reconciliation can find exactly this attempt's objects.
     */
    UUID attemptKey();

    /** A system context in the job's workspace, for the handler's own commands. */
    WorkspaceContext context();

    /** Why the attempt should stop, once a cancel, a timeout or shutdown asked it to. */
    Optional<StopReason> stopRequested();

    /**
     * Records a new step (T4, event {@code JOB_STEP_CHANGED}), fenced on job, attempt and owner run.
     *
     * @return false if the attempt no longer owns the job; the handler should stop without finalizing
     */
    boolean step(String step);

    /**
     * Reports a measured percentage of the current step. Sent to live listeners only, never stored
     * (specification 05, section 5.4); call it only when the work can really be measured.
     */
    void progress(int percent);
}
