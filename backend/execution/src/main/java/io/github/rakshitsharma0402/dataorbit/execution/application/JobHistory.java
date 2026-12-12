package io.github.rakshitsharma0402.dataorbit.execution.application;

import io.github.rakshitsharma0402.dataorbit.execution.api.JobKind;
import io.github.rakshitsharma0402.dataorbit.kernel.api.CorrelationId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEvent;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Principal;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ResourceRef;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Records a job's history in the transaction of the change it describes: the entry in
 * {@code execution_job_events} and, where specification 04 names one, the outbox event.
 */
final class JobHistory {

    /** Job event type → outbox event type (specification 04, section 3). Absent: stored only. */
    private static final Map<String, String> OUTBOX = Map.ofEntries(
            Map.entry("JOB_CREATED", "execution.job.created"),
            Map.entry("JOB_STARTED", "execution.job.started"),
            Map.entry("JOB_CANCELLED", "execution.job.cancelled"),
            Map.entry("JOB_SUCCEEDED", "execution.job.succeeded"),
            Map.entry("JOB_RETRY_SCHEDULED", "execution.job.retry-scheduled"),
            Map.entry("JOB_FAILED", "execution.job.failed"),
            Map.entry("JOB_RECOVERY_REQUIRED", "execution.job.recovery-required"),
            Map.entry("JOB_REVIEW_RETRIED", "execution.job.review-retried"),
            Map.entry("JOB_REVIEW_CLOSED", "execution.job.failed"));

    private final JobRepository repository;
    private final DomainEventPublisher events;

    JobHistory(JobRepository repository, DomainEventPublisher events) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.events = Objects.requireNonNull(events, "events");
    }

    /**
     * Records one event. {@code details} must hold small, safe values only; {@code null} values are
     * left out.
     */
    void record(WorkspaceId workspaceId, JobId jobId, JobKind kind, String type, Map<String, Object> details,
            Principal actor, CorrelationId correlationId, Instant now) {
        Map<String, Object> payload = new LinkedHashMap<>();
        details.forEach((key, value) -> {
            if (value != null) {
                payload.put(key, value);
            }
        });
        repository.appendEvent(jobId, workspaceId, type, payload, now);
        String outboxType = OUTBOX.get(type);
        if (outboxType != null) {
            Map<String, Object> data = new LinkedHashMap<>(payload);
            data.put("kind", kind.name());
            data.put("event", type);
            events.publish(DomainEvent.of(outboxType, now, workspaceId, actor, correlationId,
                    ResourceRef.of("JOB", jobId), data));
        }
    }
}
