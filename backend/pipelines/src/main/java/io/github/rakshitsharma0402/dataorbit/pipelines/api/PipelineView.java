package io.github.rakshitsharma0402.dataorbit.pipelines.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.PipelineId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A pipeline.
 *
 * @param activeVersionId     the version runs and schedules use, or {@code null} while only drafts exist
 * @param activeVersionNumber that version's number, or {@code null}
 * @param latestVersionNumber the newest version's number
 */
public record PipelineView(PipelineId pipelineId, WorkspaceId workspaceId, String name, String description,
        UUID activeVersionId, Integer activeVersionNumber, int latestVersionNumber, Instant createdAt,
        Instant updatedAt) {

    public PipelineView {
        Objects.requireNonNull(pipelineId, "pipelineId");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
    }
}
