package io.github.rakshitsharma0402.dataorbit.execution.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;

/**
 * Starts the job of a due schedule, for one job kind. The owning domain implements it (pipelines for
 * {@code PIPELINE_RUN}), because only it knows how to plan the job.
 */
public interface ScheduleHandler {

    JobKind kind();

    /**
     * Creates the job and calls {@link ScheduleFiring#claim} in the same transaction.
     *
     * @throws io.github.rakshitsharma0402.dataorbit.kernel.api.DataOrbitException when no job can start
     *         (its error code is recorded on the schedule, which still moves to its next slot)
     */
    JobId fire(ScheduleFiring firing);
}
