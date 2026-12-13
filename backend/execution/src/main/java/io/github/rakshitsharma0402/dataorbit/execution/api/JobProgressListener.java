package io.github.rakshitsharma0402.dataorbit.execution.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;

/**
 * Receives measured progress of running jobs, in memory only (specification 05, section 5.4). Losing
 * a notification changes nothing; the job's state and step are durable elsewhere.
 */
@FunctionalInterface
public interface JobProgressListener {

    /**
     * @param percent the measured percentage of the step, or {@code null} when only the step changed
     */
    void progressed(WorkspaceId workspaceId, JobId jobId, String step, Integer percent);

    /** A listener that ignores everything. */
    JobProgressListener NONE = (workspace, job, step, percent) -> { };
}
