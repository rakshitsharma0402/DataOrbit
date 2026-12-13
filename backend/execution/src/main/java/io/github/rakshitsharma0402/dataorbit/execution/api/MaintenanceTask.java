package io.github.rakshitsharma0402.dataorbit.execution.api;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;

/**
 * A maintenance task as recorded.
 *
 * @param taskId         the task
 * @param workspaceId    the workspace of the subject
 * @param type           what the task does
 * @param subjectId      the subject (asset version, ingestion request)
 * @param state          the recorded state
 * @param targetProvider the storage provider of the target object
 * @param targetKey      the target's object key
 * @param expectedSha256 the SHA-256 the target must have
 * @param dueAt          when the task may run (next)
 * @param attemptCount   how many times it was claimed
 * @param lastError      the safe reason of the last retry or block, or {@code null}
 */
public record MaintenanceTask(UUID taskId, WorkspaceId workspaceId, TaskType type, UUID subjectId, TaskState state,
        String targetProvider, String targetKey, String expectedSha256, Instant dueAt, int attemptCount,
        String lastError, Instant updatedAt) {

    public MaintenanceTask {
        Objects.requireNonNull(taskId, "taskId");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(subjectId, "subjectId");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(targetProvider, "targetProvider");
        Objects.requireNonNull(targetKey, "targetKey");
        Objects.requireNonNull(expectedSha256, "expectedSha256");
        Objects.requireNonNull(dueAt, "dueAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
    }
}
