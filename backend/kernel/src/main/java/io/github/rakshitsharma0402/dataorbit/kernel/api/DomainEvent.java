package io.github.rakshitsharma0402.dataorbit.kernel.api;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * A durable domain event: a past-tense fact (specification 05, section 5). It is written to the
 * outbox in the same transaction as the change it describes, through {@link DomainEventPublisher}.
 *
 * @param eventId       unique ID, used by listeners to ignore a repeated delivery
 * @param type          {@code <domain>.<entity>.<past-tense-verb>}, for example {@code identity.account.created}
 * @param schemaVersion version of the {@code data} shape; changes only on a breaking change
 * @param occurredAt    when the fact happened
 * @param workspaceId   the workspace, or {@code null} for platform events (accounts, logins)
 * @param actor         who caused it
 * @param correlationId the request or operation that caused it
 * @param subject       the resource it is about, or {@code null}
 * @param data          a small, safe object: identifiers, states, counts. Never data content, paths,
 *                      object keys or secrets
 */
public record DomainEvent(
        EventId eventId,
        String type,
        int schemaVersion,
        Instant occurredAt,
        WorkspaceId workspaceId,
        Principal actor,
        CorrelationId correlationId,
        ResourceRef subject,
        Map<String, Object> data) {

    private static final Pattern TYPE = Pattern.compile("[a-z]+(-[a-z]+)*(\\.[a-z]+(-[a-z]+)*){2}");

    public DomainEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(correlationId, "correlationId");
        data = Map.copyOf(Objects.requireNonNull(data, "data"));
        if (!TYPE.matcher(type).matches()) {
            throw new IllegalArgumentException("event type must be <domain>.<entity>.<verb> in kebab case");
        }
        if (schemaVersion < 1) {
            throw new IllegalArgumentException("schemaVersion must be 1 or more");
        }
    }

    /** A new event of schema version 1 with a random ID. */
    public static DomainEvent of(String type, Instant occurredAt, WorkspaceId workspaceId, Principal actor,
            CorrelationId correlationId, ResourceRef subject, Map<String, Object> data) {
        return new DomainEvent(EventId.random(), type, 1, occurredAt, workspaceId, actor, correlationId, subject, data);
    }

    /** The workspace, if the event belongs to one. */
    public Optional<WorkspaceId> workspace() {
        return Optional.ofNullable(workspaceId);
    }

    /** The domain that published it: the first part of the type. */
    public String domain() {
        return type.substring(0, type.indexOf('.'));
    }
}
