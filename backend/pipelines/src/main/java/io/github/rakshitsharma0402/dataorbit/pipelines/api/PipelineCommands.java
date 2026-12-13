package io.github.rakshitsharma0402.dataorbit.pipelines.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.PipelineId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;

/**
 * Creates pipelines and publishes their versions (specification 02, section 2.7). Each call parses
 * and validates the text (specification 06), then stores the version in one short transaction with an
 * outbox event. Permission {@code pipeline.write}.
 */
public interface PipelineCommands {

    /**
     * Creates a pipeline named by the definition, with it as version 1, active unless a draft.
     *
     * @throws PipelineDefinitionInvalidException if the definition is invalid (a new pipeline needs a valid one)
     * @throws PipelineException {@link PipelineErrors#PIPELINE_NAME_TAKEN} if the workspace has a pipeline of that name
     */
    PipelineVersionView create(WorkspaceContext context, NewDefinition definition);

    /**
     * Publishes the next version of a pipeline; a valid non-draft version becomes the active one. The
     * definition's name must stay the pipeline's name. An invalid definition is stored only as a draft.
     *
     * @throws PipelineDefinitionInvalidException if it is invalid and not a draft
     */
    PipelineVersionView publishVersion(WorkspaceContext context, PipelineId pipelineId, NewDefinition definition);

    /**
     * Makes a stored valid version the active one, for example to go back to an earlier version.
     *
     * @throws PipelineException {@link PipelineErrors#PIPELINE_VERSION_INVALID} for an invalid version
     */
    PipelineVersionView activate(WorkspaceContext context, PipelineId pipelineId, int versionNumber);

    /** Checks a definition without storing anything. Permission {@code pipeline.read}. */
    ValidationResult validate(WorkspaceContext context, SourceFormat format, String text);
}
