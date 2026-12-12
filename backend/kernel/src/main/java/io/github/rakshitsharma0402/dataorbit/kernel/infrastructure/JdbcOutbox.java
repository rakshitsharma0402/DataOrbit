package io.github.rakshitsharma0402.dataorbit.kernel.infrastructure;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEvent;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Principal;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes events to {@code platform_outbox} in the caller's transaction (specification 02, section 3).
 * The table's identity column gives each event its {@code sequence}.
 */
public final class JdbcOutbox implements DomainEventPublisher {

    /** Largest serialized {@code data} object (specification 05, section 5.2). */
    public static final int MAX_DATA_BYTES = 16 * 1024;

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Runnable afterCommit;

    public JdbcOutbox(JdbcClient jdbc, JsonMapper json) {
        this(jdbc, json, () -> { });
    }

    /**
     * @param afterCommit runs after a transaction that published events commits, to wake the relay
     *                    so live updates are not delayed until its next scheduled run
     */
    public JdbcOutbox(JdbcClient jdbc, JsonMapper json, Runnable afterCommit) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.json = Objects.requireNonNull(json, "json");
        this.afterCommit = Objects.requireNonNull(afterCommit, "afterCommit");
    }

    @Override
    public void publish(DomainEvent event) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Events are written in the transaction of the change they describe");
        }
        String data = json.writeValueAsString(event.data());
        if (data.getBytes(StandardCharsets.UTF_8).length > MAX_DATA_BYTES) {
            throw new IllegalArgumentException("Event data is larger than 16 KiB: " + event.type());
        }
        jdbc.sql("""
                INSERT INTO platform_outbox (event_id, event_type, schema_version, workspace_id, occurred_at, payload)
                VALUES (:eventId, :type, :schemaVersion, :workspaceId, :occurredAt, CAST(:payload AS JSONB))
                """)
                .param("eventId", event.eventId().value())
                .param("type", event.type())
                .param("schemaVersion", event.schemaVersion())
                .param("workspaceId", event.workspace().map(w -> w.value()).orElse(null))
                .param("occurredAt", Timestamp.from(event.occurredAt()))
                .param("payload", json.writeValueAsString(envelope(event)))
                .update();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                JdbcOutbox.this.afterCommit.run();
            }
        });
    }

    /** The stored envelope: everything except {@code sequence}, which the table assigns. */
    static Map<String, Object> envelope(DomainEvent event) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", event.eventId().toString());
        envelope.put("type", event.type());
        envelope.put("schemaVersion", event.schemaVersion());
        envelope.put("occurredAt", event.occurredAt().toString());
        envelope.put("workspaceId", event.workspace().map(Object::toString).orElse(null));
        envelope.put("actor", switch (event.actor()) {
            case Principal.AccountPrincipal account -> Map.of("type", "ACCOUNT", "id", account.accountId().toString());
            case Principal.SystemPrincipal system -> Map.of("type", "SYSTEM");
        });
        envelope.put("correlationId", event.correlationId().toString());
        envelope.put("subject", event.subject() == null ? null
                : Map.of("type", event.subject().type(), "id", event.subject().id().toString()));
        envelope.put("data", event.data());
        return envelope;
    }
}
