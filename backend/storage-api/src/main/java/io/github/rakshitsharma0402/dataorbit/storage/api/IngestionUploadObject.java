package io.github.rakshitsharma0402.dataorbit.storage.api;

import java.util.Objects;
import java.util.UUID;

/**
 * The staged bytes of one upload attempt of an ingestion request (ADR-0019). The attempt is part of
 * the key, so a repeated upload never overwrites an earlier attempt's bytes and recovery can tell
 * which attempt an object belongs to (ADR-0003, generalized to v2).
 *
 * @param workspaceId     the workspace of the ingestion request
 * @param requestId       the ingestion request
 * @param uploadAttemptId the upload attempt that writes the bytes
 */
public record IngestionUploadObject(UUID workspaceId, UUID requestId, UUID uploadAttemptId) implements WorkspaceObject {

    public IngestionUploadObject {
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(uploadAttemptId, "uploadAttemptId");
    }

    @Override
    public String objectKey() {
        return WORKSPACES + workspaceId + "/ingestion/" + requestId + "/uploads/" + uploadAttemptId + "/content";
    }
}
