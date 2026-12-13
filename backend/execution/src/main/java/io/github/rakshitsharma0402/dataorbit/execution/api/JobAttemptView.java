package io.github.rakshitsharma0402.dataorbit.execution.api;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One attempt of a job.
 *
 * @param attempt     its number, from 1
 * @param ownerRunId  the application run that claimed it
 * @param state       the recorded state
 * @param startedAt   when it was claimed
 * @param deadlineAt  when it times out
 * @param finishedAt  when it ended, or {@code null} while running
 * @param failureCode the failure code of a failed attempt, or {@code null}
 * @param retryable   whether its failure was retryable, or {@code null}
 */
public record JobAttemptView(int attempt, UUID ownerRunId, AttemptState state, Instant startedAt, Instant deadlineAt,
        Instant finishedAt, String failureCode, Boolean retryable) {

    public JobAttemptView {
        Objects.requireNonNull(ownerRunId, "ownerRunId");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(startedAt, "startedAt");
        Objects.requireNonNull(deadlineAt, "deadlineAt");
    }
}
