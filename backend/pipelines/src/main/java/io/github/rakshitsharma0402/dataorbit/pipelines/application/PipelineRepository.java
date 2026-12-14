package io.github.rakshitsharma0402.dataorbit.pipelines.application;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PipelineId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.PipelineView;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.SourceFormat;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.ValidationState;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence of pipelines and versions; only {@code pipelines_} tables. */
public interface PipelineRepository {

    /** A stored version as read back. */
    record StoredVersion(UUID versionId, PipelineId pipelineId, int versionNumber, SourceFormat sourceFormat,
            String sourceText, String canonical, int schemaVersion, String sha256, ValidationState validationState,
            List<FieldError> validationErrors, AccountId createdBy, Instant createdAt) {
    }

    void insertPipeline(WorkspaceId workspaceId, PipelineId pipelineId, String name, String description,
            AccountId createdBy, Instant now);

    /** Locks the pipeline row for this transaction and returns it. */
    Optional<PipelineView> lockPipeline(WorkspaceId workspaceId, PipelineId pipelineId);

    int nextVersionNumber(PipelineId pipelineId);

    void insertVersion(WorkspaceId workspaceId, StoredVersion version);

    /** Sets the active version and description; true when exactly one row changed. */
    boolean activate(WorkspaceId workspaceId, PipelineId pipelineId, UUID versionId, String description, Instant now);

    Optional<PipelineView> find(WorkspaceId workspaceId, PipelineId pipelineId);

    Optional<PipelineView> findByName(WorkspaceId workspaceId, String name);

    List<PipelineView> list(WorkspaceId workspaceId, PageRequest page);

    long count(WorkspaceId workspaceId);

    Optional<StoredVersion> version(WorkspaceId workspaceId, PipelineId pipelineId, int versionNumber);

    Optional<StoredVersion> version(WorkspaceId workspaceId, UUID versionId);

    List<StoredVersion> versions(WorkspaceId workspaceId, PipelineId pipelineId, PageRequest page);

    long countVersions(WorkspaceId workspaceId, PipelineId pipelineId);
}
