package io.github.rakshitsharma0402.dataorbit.governance.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.EventId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * One audit record: who did what to which resource, and when.
 *
 * @param sequence       the record's position in the log; later records have larger values
 * @param eventId        the domain event it records
 * @param workspaceId    the workspace, or {@code null} for a platform record (sign-in, sessions, accounts)
 * @param actorType      {@code ACCOUNT} or {@code SYSTEM}
 * @param actorAccountId the acting account, or {@code null} for the system
 * @param action         the audited action (the event type, see {@link AuditActions})
 * @param resourceType   the type of the resource acted on, or {@code null}
 * @param resourceId     its ID, or {@code null}
 * @param occurredAt     when it happened
 * @param correlationId  the request or operation that caused it
 * @param details        the event's small, safe data: identifiers, states and counts, never content
 */
public record AuditEntry(long sequence, EventId eventId, WorkspaceId workspaceId, String actorType,
        AccountId actorAccountId, String action, String resourceType, String resourceId, Instant occurredAt,
        String correlationId, Map<String, Object> details) {

    public AuditEntry {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(actorType, "actorType");
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(correlationId, "correlationId");
        details = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(details, "details")));
    }
}
