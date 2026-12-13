package io.github.rakshitsharma0402.dataorbit.pipelines.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.Page;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PipelineId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import java.util.Optional;
import java.util.UUID;

/** Reads pipelines and their versions. Permission {@code pipeline.read}. */
public interface PipelineQueries {

    /** The workspace's pipelines by name. */
    Page<PipelineView> list(WorkspaceContext context, PageRequest page);

    /** @throws PipelineException {@link PipelineErrors#PIPELINE_NOT_FOUND} */
    PipelineView find(WorkspaceContext context, PipelineId pipelineId);

    /** The pipeline's versions, newest first. */
    Page<PipelineVersionView> versions(WorkspaceContext context, PipelineId pipelineId, PageRequest page);

    /** @throws PipelineException {@link PipelineErrors#PIPELINE_VERSION_NOT_FOUND} */
    PipelineVersionView findVersion(WorkspaceContext context, PipelineId pipelineId, int versionNumber);

    /** A version by its ID, in the context's workspace. */
    Optional<PipelineVersionView> findVersion(WorkspaceContext context, UUID versionId);
}
