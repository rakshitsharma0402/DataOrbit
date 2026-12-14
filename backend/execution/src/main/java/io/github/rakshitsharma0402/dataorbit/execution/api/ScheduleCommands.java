package io.github.rakshitsharma0402.dataorbit.execution.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import java.util.List;
import java.util.UUID;

/** Creates and replaces schedules (#116). */
public interface ScheduleCommands {

    /**
     * Replaces every schedule of a subject with new ones, inside the caller's transaction, so the
     * schedules change atomically with the fact they follow (a pipeline's active version). Old
     * schedules become {@link ScheduleState#REPLACED}. A cron schedule fires first at its next slot;
     * a one-time schedule whose instant has passed is created {@link ScheduleState#FINISHED} and never fires.
     *
     * @throws IllegalStateException    outside a transaction
     * @throws IllegalArgumentException for an invalid cron expression or time zone
     */
    List<ScheduleView> replace(WorkspaceContext context, JobKind kind, UUID subjectId, List<NewSchedule> schedules);
}
