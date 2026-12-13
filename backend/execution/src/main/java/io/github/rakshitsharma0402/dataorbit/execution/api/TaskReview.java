package io.github.rakshitsharma0402.dataorbit.execution.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.Page;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import java.util.UUID;

/**
 * Lists maintenance tasks and resolves blocked ones with confirmed review actions (M3, closing V1
 * limitations L10 and L11). Every action is recorded as an event.
 */
public interface TaskReview {

    /** The workspace's tasks, optionally in one state, most recently changed first. Permission {@code job.read}. */
    Page<MaintenanceTask> list(WorkspaceContext context, TaskState state, PageRequest page);

    /**
     * Review action "retry": runs the blocked task's handler again now, which re-checks the evidence
     * before it changes anything. The task completes when the evidence is now clear; otherwise it stays
     * {@code BLOCKED} with the new reason and the action is refused. Records
     * {@code execution.maintenance-task.review-retried}. Permission {@code job.review}.
     *
     * @throws JobException {@link JobErrors#TASK_NOT_FOUND}, or {@link JobErrors#TASK_NOT_REVIEWABLE}
     *         if the task is not {@code BLOCKED} or its evidence is still uncertain
     */
    MaintenanceTask reviewRetry(WorkspaceContext context, UUID taskId);

    /**
     * Review action "close": ends a blocked task as {@code CLOSED} and leaves its bytes as they are.
     * Records {@code execution.maintenance-task.review-closed}. Permission {@code job.review}.
     *
     * @throws JobException {@link JobErrors#TASK_NOT_FOUND} or {@link JobErrors#TASK_NOT_REVIEWABLE}
     */
    MaintenanceTask reviewClose(WorkspaceContext context, UUID taskId);
}
