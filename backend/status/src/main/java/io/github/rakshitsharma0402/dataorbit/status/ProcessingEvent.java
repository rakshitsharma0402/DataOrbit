package io.github.rakshitsharma0402.dataorbit.status;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One append-only processing event (handbook chapter 12).
 *
 * @param eventId the event
 * @param sequence the insertion order, stable for pagination
 * @param datasetId the dataset
 * @param jobId the job, or {@code null} for an upload event
 * @param type the event type, such as {@code UPLOAD_STAGED} or {@code JOB_COMPLETED}
 * @param occurredAt when it committed
 * @param payloadJson a small, safe JSON object, or {@code null}; never CSV content
 */
public record ProcessingEvent(
        UUID eventId, long sequence, UUID datasetId, UUID jobId, String type, Instant occurredAt, String payloadJson) {

    public ProcessingEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(datasetId, "datasetId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(occurredAt, "occurredAt");
    }
}
