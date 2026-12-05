package io.github.rakshitsharma0402.dataorbit.workflow;

import java.util.UUID;

import io.github.rakshitsharma0402.dataorbit.status.DatasetNotFoundException;
import io.github.rakshitsharma0402.dataorbit.status.JobConflictException;

/**
 * Execute: processing one staged dataset as a durable job (handbook chapters 11 and 24).
 */
public interface WorkflowService {

    /**
     * Claims a new job for the dataset and runs it to a terminal state: validate, then classify and
     * store a valid file, or quarantine an invalid one, then commit the outcome atomically. Runs
     * synchronously; the job's progress is visible through its committed state meanwhile.
     *
     * <p>An operational failure (an unreadable staged file, a classifier defect, a failed or
     * mismatched copy) ends the job in FAILED with a safe diagnostic and staging kept; it is returned,
     * not thrown. An invalid file is not a failure: it is quarantined and the job COMPLETED.
     *
     * @throws DatasetNotFoundException if the dataset does not exist
     * @throws JobConflictException if the dataset is not STAGED, already has a job, or already has a
     *     disposition; nothing was started
     */
    ExecutionResult execute(UUID datasetId);

    /**
     * A controlled manual retry (handbook chapters 11 and 18): claims a new job, with a new job ID,
     * for a dataset whose every earlier job FAILED and none is blocked for review, then runs the
     * same sequence as {@link #execute}. Earlier jobs and their events stay as history.
     *
     * @throws DatasetNotFoundException if the dataset does not exist
     * @throws JobConflictException if the dataset is not eligible for a retry; nothing was started
     */
    ExecutionResult retry(UUID datasetId);
}
