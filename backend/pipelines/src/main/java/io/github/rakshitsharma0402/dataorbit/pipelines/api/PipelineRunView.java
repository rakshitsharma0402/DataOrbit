package io.github.rakshitsharma0402.dataorbit.pipelines.api;

import io.github.rakshitsharma0402.dataorbit.execution.api.JobState;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PipelineId;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * A pipeline run: a {@code PIPELINE_RUN} job of the pipeline (specification 04), with the version,
 * parameters and input versions it was planned with. The run ID is the job ID.
 *
 * @param inputVersions the asset version read for each input alias, fixed when the run was planned
 * @param steps         the nodes in run order; empty in lists
 */
public record PipelineRunView(JobId runId, PipelineId pipelineId, UUID pipelineVersionId, int versionNumber,
        JobState state, String step, RunTrigger trigger, UUID scheduleId, Map<String, Object> parameters,
        Map<String, UUID> inputVersions, String failureCode, String safeDiagnostic, AccountId createdBy,
        Instant createdAt, Instant updatedAt, Instant finishedAt, List<RunStepView> steps) {

    public PipelineRunView {
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(pipelineId, "pipelineId");
        Objects.requireNonNull(pipelineVersionId, "pipelineVersionId");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(trigger, "trigger");
        parameters = Map.copyOf(parameters);
        inputVersions = Map.copyOf(inputVersions);
        Objects.requireNonNull(createdAt, "createdAt");
        steps = List.copyOf(steps);
    }
}
