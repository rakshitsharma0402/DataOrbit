package io.github.rakshitsharma0402.dataorbit.execution.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import io.github.rakshitsharma0402.dataorbit.execution.api.MaintenanceTask;
import io.github.rakshitsharma0402.dataorbit.execution.api.NewTask;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskState;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskType;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Page;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ApplicationRunId;

/** Persistence of {@code execution_maintenance_tasks}. Every state change is conditional. */
public interface TaskRepository {

    /** Inserts a PENDING task; false if an open task of the type exists for the subject. */
    boolean insert(UUID taskId, NewTask task, Instant now);

    Optional<MaintenanceTask> latest(UUID subjectId, TaskType type);

    /** IDs of tasks due at {@code now}, oldest due first. */
    List<UUID> due(Instant now, int limit);

    /** PENDING or RETRY_PENDING and due → RUNNING for {@code run}; the claimed task if exactly one row changed. */
    Optional<MaintenanceTask> claim(UUID taskId, ApplicationRunId run, Instant now);

    /** RUNNING for {@code run} → COMPLETED; true if exactly one row changed. */
    boolean complete(UUID taskId, ApplicationRunId run, Instant now);

    /** RUNNING for {@code run} → RETRY_PENDING due at {@code dueAt}. */
    boolean retry(UUID taskId, ApplicationRunId run, String reason, Instant dueAt, Instant now);

    /** RUNNING for {@code run} → BLOCKED. */
    boolean block(UUID taskId, ApplicationRunId run, String reason, Instant now);

    Optional<MaintenanceTask> find(WorkspaceId workspaceId, UUID taskId);

    /** The workspace's tasks, optionally in one state, most recently changed first. */
    Page<MaintenanceTask> list(WorkspaceId workspaceId, TaskState state, PageRequest page);

    /** BLOCKED → RUNNING for {@code run} (a review retry); the claimed task if exactly one row changed. */
    Optional<MaintenanceTask> claimBlocked(WorkspaceId workspaceId, UUID taskId, ApplicationRunId run, Instant now);

    /** BLOCKED → CLOSED (a review close); true if exactly one row changed. */
    boolean close(WorkspaceId workspaceId, UUID taskId, String reason, Instant now);

    /** RUNNING tasks of any other run → BLOCKED; returns how many. */
    int blockAbandoned(ApplicationRunId currentRun, String reason, Instant now);
}
