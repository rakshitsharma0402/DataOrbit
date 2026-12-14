package io.github.rakshitsharma0402.dataorbit.execution.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import java.util.List;
import java.util.UUID;

/** Reads schedules. Callers check the read permission of the subject's domain. */
public interface ScheduleQueries {

    /** The current schedules of a subject (not the replaced ones), in definition order. */
    List<ScheduleView> current(WorkspaceId workspaceId, JobKind kind, UUID subjectId);
}
