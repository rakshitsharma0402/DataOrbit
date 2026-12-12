package io.github.rakshitsharma0402.dataorbit.kernel.infrastructure;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;

import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventListener;
import io.github.rakshitsharma0402.dataorbit.kernel.api.EventId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PublishedEvent;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Delivers committed outbox events to the in-process listeners (specification 05, section 5.3). It
 * reads unpublished rows in {@code event_sequence} order, gives each event to every listener, and
 * marks it published only after all of them succeeded. A listener failure stops the batch; the
 * event and the ones after it are delivered on a later run, so order is kept. Only rows that were
 * committed are visible, so an event of a rolled-back transaction is never delivered.
 *
 * <p>One application owns the database (ADR-0002), so one relay runs; {@link #deliverPending} is
 * synchronized so that the scheduled run and a run woken after a commit never overlap.
 */
public final class OutboxRelay {

    private static final Logger LOG = LoggerFactory.getLogger(OutboxRelay.class);
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Supplier<List<DomainEventListener>> listeners;
    private final Clock clock;
    private final int batchSize;

    public OutboxRelay(JdbcClient jdbc, JsonMapper json, List<DomainEventListener> listeners, Clock clock, int batchSize) {
        this(jdbc, json, fixed(listeners), clock, batchSize);
    }

    /**
     * @param listeners looked up on each run, so that listeners which themselves publish events
     *                  (and so need the outbox) can be created after the relay
     */
    public OutboxRelay(JdbcClient jdbc, JsonMapper json, Supplier<List<DomainEventListener>> listeners, Clock clock,
            int batchSize) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.json = Objects.requireNonNull(json, "json");
        this.listeners = Objects.requireNonNull(listeners, "listeners");
        this.clock = Objects.requireNonNull(clock, "clock");
        if (batchSize < 1) {
            throw new IllegalArgumentException("batchSize must be positive");
        }
        this.batchSize = batchSize;
    }

    /**
     * Delivers unpublished events until none is left or a listener fails.
     *
     * @return the number of events delivered and marked published
     */
    public synchronized int deliverPending() {
        int delivered = 0;
        while (true) {
            List<PublishedEvent> batch = jdbc.sql("""
                    SELECT event_id, event_type, event_sequence, workspace_id, payload::text AS payload
                    FROM platform_outbox WHERE published_at IS NULL ORDER BY event_sequence LIMIT :limit
                    """)
                    .param("limit", batchSize)
                    .query((rs, row) -> event(rs.getObject("event_id", UUID.class), rs.getString("event_type"),
                            rs.getLong("event_sequence"), rs.getObject("workspace_id", UUID.class), rs.getString("payload")))
                    .list();
            if (batch.isEmpty()) {
                return delivered;
            }
            for (PublishedEvent event : batch) {
                if (!deliver(event)) {
                    return delivered;
                }
                markPublished(event);
                delivered++;
            }
        }
    }

    private static Supplier<List<DomainEventListener>> fixed(List<DomainEventListener> listeners) {
        List<DomainEventListener> copy = List.copyOf(listeners);
        return () -> copy;
    }

    private boolean deliver(PublishedEvent event) {
        for (DomainEventListener listener : listeners.get()) {
            try {
                listener.on(event);
            } catch (RuntimeException e) {
                LOG.warn("Listener {} failed on event {} ({}); it is delivered again later", listener.name(),
                        event.eventId(), event.type(), e);
                return false;
            }
        }
        return true;
    }

    /** Marks one event published. Package-visible so tests can simulate a crash before it. */
    void markPublished(PublishedEvent event) {
        jdbc.sql("UPDATE platform_outbox SET published_at = :now WHERE event_id = :id AND published_at IS NULL")
                .param("id", event.eventId().value())
                .param("now", Timestamp.from(clock.instant()))
                .update();
    }

    /** Removes published events older than the retention (7 days in specification 05). */
    public int removePublishedBefore(Duration retention) {
        return jdbc.sql("DELETE FROM platform_outbox WHERE published_at IS NOT NULL AND published_at < :before")
                .param("before", Timestamp.from(clock.instant().minus(retention)))
                .update();
    }

    private PublishedEvent event(UUID eventId, String type, long sequence, UUID workspaceId, String payload) {
        Map<String, Object> envelope = new java.util.LinkedHashMap<>(json.readValue(payload, MAP));
        envelope.put("sequence", sequence);
        return new PublishedEvent(new EventId(eventId), type, sequence,
                workspaceId == null ? null : new WorkspaceId(workspaceId), envelope);
    }
}
