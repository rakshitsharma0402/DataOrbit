package io.github.rakshitsharma0402.dataorbit.pipelines.api;

import io.github.rakshitsharma0402.dataorbit.execution.api.JobState;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Page;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PipelineId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import java.time.Instant;

/** Runs of pipelines (specification 02, section 2.7). */
public interface PipelineRuns {

    /**
     * Plans a run and queues it as a {@code PIPELINE_RUN} job in one short transaction. Planning checks
     * the parameters, resolves every input to an asset version (fixed for the run), checks the outputs,
     * and checks the columns named by native operations and quality rules against the input schemas.
     * Permission {@code pipeline.run}.
     *
     * @throws PipelineException {@link PipelineErrors#PIPELINE_NOT_FOUND},
     *         {@link PipelineErrors#PIPELINE_VERSION_NOT_FOUND}, {@link PipelineErrors#PIPELINE_VERSION_INVALID}
     * @throws PipelineFieldException {@link PipelineErrors#PIPELINE_PARAMETERS_INVALID} (400) or
     *         {@link PipelineErrors#PIPELINE_PLAN_INVALID} (422, codes {@code UNKNOWN_ASSET}, {@code COLUMN_UNKNOWN})
     */
    PipelineRunView run(WorkspaceContext context, PipelineId pipelineId, RunRequest request);

    /**
     * The pipeline's runs, newest first, optionally only one state and only those created in
     * {@code [createdFrom, createdTo)}. Permission {@code pipeline.read}.
     */
    Page<PipelineRunView> runs(WorkspaceContext context, PipelineId pipelineId, JobState state, Instant createdFrom,
            Instant createdTo, PageRequest page);

    /** One run with its steps. Permission {@code pipeline.read}. */
    PipelineRunView findRun(WorkspaceContext context, PipelineId pipelineId, JobId runId);
}
