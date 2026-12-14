package io.github.rakshitsharma0402.dataorbit.execution.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import java.time.Instant;
import java.util.UUID;

/** One due slot of a schedule, handed to its {@link ScheduleHandler}. */
public interface ScheduleFiring {

    UUID scheduleId();

    WorkspaceId workspaceId();

    UUID subjectId();

    /** The run parameter values of the schedule, as a JSON object. */
    String parametersJson();

    /** The slot being fired; slots missed before it are not fired separately. */
    Instant slot();

    /**
     * Moves the schedule past this slot and records the job. Call it inside the transaction that
     * creates {@code jobId}, so the job and the fire commit together or not at all.
     *
     * @return false when the schedule changed meanwhile (replaced, or fired already): the caller must
     *         then roll its transaction back
     */
    boolean claim(JobId jobId);
}
