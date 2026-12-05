package io.github.rakshitsharma0402.dataorbit.workflow;

import java.util.Objects;
import java.util.UUID;

import io.github.rakshitsharma0402.dataorbit.status.JobState;

/**
 * The outcome of one Execute: the job and the terminal state it reached. COMPLETED covers both a
 * stored and a quarantined file; the dataset's disposition says which.
 *
 * @param jobId the job that ran
 * @param datasetId the dataset it processed
 * @param state COMPLETED or FAILED
 */
public record ExecutionResult(UUID jobId, UUID datasetId, JobState state) {

    public ExecutionResult {
        Objects.requireNonNull(jobId, "jobId");
        Objects.requireNonNull(datasetId, "datasetId");
        Objects.requireNonNull(state, "state");
        if (!state.isTerminal()) {
            throw new IllegalArgumentException("an execution result must be COMPLETED or FAILED");
        }
    }
}
