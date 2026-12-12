package io.github.rakshitsharma0402.dataorbit.execution.api;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;

/**
 * A maintenance task to schedule. The target is the exact stored object the task may act on, with
 * the checksum it must still have; execution stores them and never interprets them.
 *
 * @param workspaceId    the workspace of the subject
 * @param type           what the task does
 * @param subjectId      the subject (asset version, ingestion request)
 * @param targetProvider the storage provider of the target object
 * @param targetKey      the target's object key, opaque to execution
 * @param expectedSha256 the SHA-256 the target must have, as 64 lowercase hexadecimal characters
 * @param dueAt          when the task may run
 */
public record NewTask(WorkspaceId workspaceId, TaskType type, UUID subjectId, String targetProvider, String targetKey,
        String expectedSha256, Instant dueAt) {

    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern PROVIDER = Pattern.compile("[a-z][a-z0-9-]*");

    public NewTask {
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(subjectId, "subjectId");
        Objects.requireNonNull(targetProvider, "targetProvider");
        Objects.requireNonNull(targetKey, "targetKey");
        Objects.requireNonNull(expectedSha256, "expectedSha256");
        Objects.requireNonNull(dueAt, "dueAt");
        if (!PROVIDER.matcher(targetProvider).matches()) {
            throw new IllegalArgumentException("targetProvider must be a provider identifier");
        }
        if (targetKey.isEmpty() || targetKey.length() > 1024) {
            throw new IllegalArgumentException("targetKey must have 1 to 1024 characters");
        }
        if (!SHA256.matcher(expectedSha256).matches()) {
            throw new IllegalArgumentException("expectedSha256 must be 64 lowercase hexadecimal characters");
        }
    }
}
