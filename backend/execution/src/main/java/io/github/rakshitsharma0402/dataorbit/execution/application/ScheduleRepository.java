package io.github.rakshitsharma0402.dataorbit.execution.application;

import io.github.rakshitsharma0402.dataorbit.execution.api.JobKind;
import io.github.rakshitsharma0402.dataorbit.execution.api.NewSchedule;
import io.github.rakshitsharma0402.dataorbit.execution.api.ScheduleState;
import io.github.rakshitsharma0402.dataorbit.execution.api.ScheduleView;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Persistence of schedules. */
public interface ScheduleRepository {

    /** Marks every schedule of the subject that is not replaced yet as replaced; returns how many. */
    int replaceAll(WorkspaceId workspaceId, JobKind kind, UUID subjectId, Instant now);

    void insert(UUID scheduleId, WorkspaceId workspaceId, JobKind kind, UUID subjectId, NewSchedule schedule,
            ScheduleState state, Instant nextFireAt, AccountId createdBy, Instant now);

    List<ScheduleView> current(WorkspaceId workspaceId, JobKind kind, UUID subjectId);

    /** Active schedules with {@code next_fire_at <= now}, oldest slot first. */
    List<ScheduleView> due(Instant now, int limit);

    /**
     * Moves an active schedule from {@code slot} to {@code next} (or finishes it when {@code next} is
     * null) and records the fire; fenced on the schedule still being active at {@code slot}.
     *
     * @return the number of rows changed: 1, or 0 when the schedule changed meanwhile
     */
    int advance(UUID scheduleId, Instant slot, Instant next, Instant firedAt, String outcome, UUID jobId,
            String failureCode);
}
