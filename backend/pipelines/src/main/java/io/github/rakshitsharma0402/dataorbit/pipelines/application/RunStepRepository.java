package io.github.rakshitsharma0402.dataorbit.pipelines.application;

import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.RunStepView;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.StepState;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence of run steps; only {@code pipelines_run_steps}. Every call is its own short statement. */
public interface RunStepRepository {

    /** One node of the plan. */
    record PlannedStep(String nodeId, String nodeType, int position) {
    }

    /** What a write node wrote, recorded before the run finalizes. */
    record WrittenOutput(String alias, UUID assetId, UUID versionId, long sizeBytes, String sha256) {
    }

    /** Inserts the steps as {@code PENDING} for this job attempt, or resets the rows of an earlier attempt. */
    void prepare(WorkspaceId workspaceId, JobId jobId, UUID pipelineVersionId, int jobAttempt, List<PlannedStep> steps);

    void started(JobId jobId, String nodeId, int attempt, Instant now);

    void succeeded(JobId jobId, String nodeId, Long rowCount, Instant now);

    void quality(JobId jobId, String nodeId, String outcome, String resultsJson);

    void written(JobId jobId, String nodeId, WrittenOutput output);

    void failed(JobId jobId, String nodeId, String failureCode, String safeDiagnostic, Instant now);

    /** Sets every step of the job in one of {@code from} to {@code to}. */
    void finishOpen(JobId jobId, List<StepState> from, StepState to, Instant now);

    List<RunStepView> steps(WorkspaceId workspaceId, JobId jobId);

    /** The output a write node recorded in a given job attempt, if any. */
    Optional<WrittenOutput> written(JobId jobId, String nodeId, int jobAttempt);
}
