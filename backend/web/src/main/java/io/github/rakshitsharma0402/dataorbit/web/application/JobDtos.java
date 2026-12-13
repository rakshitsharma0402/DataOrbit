package io.github.rakshitsharma0402.dataorbit.web.application;

import io.github.rakshitsharma0402.dataorbit.execution.api.AttemptState;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobAttemptView;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobEventView;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobKind;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobState;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobView;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Response bodies of the {@code /api/v2} job endpoints (specification 04 and 05). */
public final class JobDtos {

    private JobDtos() {
    }

    /** A job: its state, current step and outcome. Percentages are sent live over the WebSocket only. */
    public record Job(String jobId, JobKind kind, String subjectId, JobState state, String step, int attemptCount,
            int maxAttempts, Instant nextAttemptAt, boolean cancelRequested, String failureCode, String safeDiagnostic,
            String createdBy, Instant createdAt, Instant updatedAt, Instant finishedAt) {
        static Job of(JobView view) {
            return new Job(view.jobId().toString(), view.kind(), view.subjectId().toString(), view.state(), view.step(),
                    view.attemptCount(), view.maxAttempts(), view.nextAttemptAt(), view.cancelRequested(),
                    view.failureCode(), view.safeDiagnostic(),
                    view.createdBy() == null ? null : view.createdBy().toString(), view.createdAt(), view.updatedAt(),
                    view.finishedAt());
        }
    }

    /** One attempt of a job. */
    public record JobAttempt(int attempt, AttemptState state, Instant startedAt, Instant deadlineAt,
            Instant finishedAt, String failureCode, Boolean retryable) {
        static JobAttempt of(JobAttemptView view) {
            return new JobAttempt(view.attempt(), view.state(), view.startedAt(), view.deadlineAt(), view.finishedAt(),
                    view.failureCode(), view.retryable());
        }
    }

    /** One entry of a job's history. */
    public record JobEvent(long sequence, String type, Instant occurredAt, Map<String, Object> details) {
        static JobEvent of(JobEventView view) {
            return new JobEvent(view.sequence(), view.type(), view.occurredAt(), view.payload());
        }
    }

    /**
     * A page of a job's history. {@code nextSequence} is the {@code afterSequence} to send next; it
     * equals the request's when nothing new has arrived.
     */
    public record JobEventPage(List<JobEvent> items, long nextSequence) {
    }
}
