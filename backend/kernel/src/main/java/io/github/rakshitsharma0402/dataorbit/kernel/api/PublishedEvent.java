package io.github.rakshitsharma0402.dataorbit.kernel.api;

import java.util.Map;
import java.util.Objects;

/**
 * A committed event as the outbox relay delivers it: the envelope of specification 05, section 5.2,
 * including the {@code sequence} the outbox assigned.
 *
 * @param eventId     the event's ID; listeners ignore an ID they have already handled
 * @param type        the event type
 * @param sequence    the outbox sequence; delivery is in this order
 * @param workspaceId the workspace, or {@code null} for platform events
 * @param envelope    the full envelope as JSON-ready values, {@code sequence} included
 */
public record PublishedEvent(EventId eventId, String type, long sequence, WorkspaceId workspaceId,
        Map<String, Object> envelope) {

    public PublishedEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(envelope, "envelope");
    }

    /** The domain that published it: the first part of the type. */
    public String domain() {
        return type.substring(0, type.indexOf('.'));
    }

    /** A value of the envelope's {@code subject}, if it has one. */
    @SuppressWarnings("unchecked")
    public String subjectId() {
        return envelope.get("subject") instanceof Map<?, ?> subject ? (String) ((Map<String, Object>) subject).get("id") : null;
    }
}
