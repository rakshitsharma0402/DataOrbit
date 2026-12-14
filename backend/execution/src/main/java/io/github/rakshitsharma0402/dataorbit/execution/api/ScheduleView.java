package io.github.rakshitsharma0402.dataorbit.execution.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import java.time.Instant;
import java.util.UUID;

/**
 * A stored schedule.
 *
 * @param lastOutcome     {@code STARTED} or {@code NOT_STARTED} for the last fire, or {@code null}
 * @param lastJobId       the job the last fire started
 * @param lastFailureCode why the last fire started no job (for example {@code JOB_CONFLICT})
 */
public record ScheduleView(UUID scheduleId, WorkspaceId workspaceId, JobKind kind, UUID subjectId, int position,
        String cron, String timeZone, Instant runAt, String parametersJson, ScheduleState state, Instant nextFireAt,
        Instant lastFiredAt, String lastOutcome, UUID lastJobId, String lastFailureCode, Instant createdAt) {

    /** Whether it fires once. */
    public boolean once() {
        return runAt != null;
    }
}
