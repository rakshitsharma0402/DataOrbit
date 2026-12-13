package io.github.rakshitsharma0402.dataorbit.execution.api;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * One entry of a job's append-only history ({@code execution_job_events}).
 *
 * @param sequence   its position; later entries have larger numbers
 * @param type       the event type, for example {@code JOB_STARTED}
 * @param occurredAt when it happened
 * @param payload    small, safe details (attempt, step, failure code)
 */
public record JobEventView(long sequence, String type, Instant occurredAt, Map<String, Object> payload) {

    public JobEventView {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(occurredAt, "occurredAt");
        payload = payload == null ? Map.of() : Map.copyOf(payload);
    }
}
