package io.github.rakshitsharma0402.dataorbit.execution.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * A job as recorded.
 *
 * @param jobId           the job
 * @param workspaceId     its workspace
 * @param kind            what it does
 * @param subjectId       its subject
 * @param state           the recorded state
 * @param step            the handler's current or last step, or {@code null}
 * @param parameters      the handler's parameters
 * @param attemptCount    attempts started so far
 * @param maxAttempts     attempts allowed
 * @param timeoutSeconds  the deadline of each attempt, counted from its start
 * @param nextAttemptAt   when the next attempt is due, in {@code RETRY_PENDING}; otherwise {@code null}
 * @param cancelRequested whether a cancel was requested while it ran
 * @param failureCode     the stable failure code of a failed or uncertain job, or {@code null}
 * @param safeDiagnostic  safe text for the user, or {@code null}
 * @param createdBy       the account that caused it, or {@code null} for the system
 * @param createdAt       when it was created
 * @param updatedAt       when it last changed
 * @param finishedAt      when it reached a terminal state, or {@code null}
 */
public record JobView(JobId jobId, WorkspaceId workspaceId, JobKind kind, UUID subjectId, JobState state, String step,
        Map<String, String> parameters, int attemptCount, int maxAttempts, int timeoutSeconds, Instant nextAttemptAt,
        boolean cancelRequested, String failureCode, String safeDiagnostic, AccountId createdBy, Instant createdAt,
        Instant updatedAt, Instant finishedAt) {

    public JobView {
        Objects.requireNonNull(jobId, "jobId");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(subjectId, "subjectId");
        Objects.requireNonNull(state, "state");
        parameters = parameters == null ? Map.of() : Map.copyOf(parameters);
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
    }
}
