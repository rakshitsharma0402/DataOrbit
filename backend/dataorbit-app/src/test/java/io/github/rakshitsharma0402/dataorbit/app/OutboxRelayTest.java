package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.CorrelationId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEvent;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventListener;
import io.github.rakshitsharma0402.dataorbit.kernel.api.IdempotencyStore.StoredResponse;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Principal;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PublishedEvent;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ResourceRef;
import io.github.rakshitsharma0402.dataorbit.kernel.api.SeenEvents;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import io.github.rakshitsharma0402.dataorbit.kernel.infrastructure.JdbcIdempotencyStore;
import io.github.rakshitsharma0402.dataorbit.kernel.infrastructure.JdbcOutbox;
import io.github.rakshitsharma0402.dataorbit.kernel.infrastructure.OutboxRelay;
import io.github.rakshitsharma0402.dataorbit.kernel.infrastructure.PlatformWorker;
import tools.jackson.databind.json.JsonMapper;

/**
 * The transactional outbox and its relay on real PostgreSQL (#98; specification 05, section 5.3):
 * events of rolled-back transactions are never delivered, delivery follows {@code sequence}, rows are
 * marked only after every listener succeeded, and redelivery after a failure or crash is ignored by
 * idempotent listeners.
 */
class OutboxRelayTest {

    private static final Instant NOW = Instant.parse("2026-12-12T12:00:00Z");

    private TemporarySchema schema;
    private JdbcClient jdbc;
    private TransactionTemplate transactions;
    private JdbcOutbox outbox;
    private int wakes;

    @BeforeEach
    void setUp() throws Exception {
        schema = TemporarySchema.create();
        schema.migrate();
        DataSource dataSource = schema.dataSource();
        jdbc = JdbcClient.create(dataSource);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        outbox = new JdbcOutbox(jdbc, JsonMapper.builder().build(), () -> wakes++);
    }

    @AfterEach
    void tearDown() throws Exception {
        schema.close();
    }

    @Test
    void eventsOfARolledBackTransactionAreNeverDelivered() {
        Recording listener = new Recording();
        transactions.executeWithoutResult(status -> {
            outbox.publish(event("first"));
            status.setRollbackOnly();
        });
        publish("second");

        relay(listener).deliverPending();

        assertThat(listener.names()).containsExactly("second");
        assertThat(wakes).as("only the committed transaction wakes the relay").isEqualTo(1);
    }

    @Test
    void eventsAreDeliveredInSequenceOrderAndMarkedAfterEveryListener() {
        publish("a");
        publish("b");
        publish("c");
        Recording first = new Recording();
        List<Long> unpublishedSeenBySecond = new ArrayList<>();
        DomainEventListener second = listener("second", event -> unpublishedSeenBySecond.add(
                jdbc.sql("SELECT count(*) FROM platform_outbox WHERE published_at IS NULL").query(Long.class).single()));

        int delivered = relay(first, second).deliverPending();

        assertThat(delivered).isEqualTo(3);
        assertThat(first.names()).containsExactly("a", "b", "c");
        assertThat(first.sequences()).isSorted();
        assertThat(unpublishedSeenBySecond).as("a row stays unpublished while its listeners run").containsExactly(3L, 2L, 1L);
        assertThat(unpublished()).isZero();
        assertThat(first.events.getFirst().envelope()).containsKeys("eventId", "type", "sequence", "correlationId", "data");
    }

    @Test
    void aFailingListenerStopsTheBatchAndTheEventsAreDeliveredAgainInOrder() {
        publish("a");
        publish("b");
        AtomicBoolean fail = new AtomicBoolean(true);
        Recording recording = new Recording();
        Idempotent idempotent = new Idempotent();
        DomainEventListener flaky = listener("flaky", event -> {
            if (fail.get() && name(event).equals("b")) {
                throw new IllegalStateException("simulated listener failure");
            }
        });
        OutboxRelay relay = relay(recording, idempotent, flaky);

        assertThat(relay.deliverPending()).isEqualTo(1);
        assertThat(unpublished()).isEqualTo(1);
        fail.set(false);
        assertThat(relay.deliverPending()).isEqualTo(1);

        assertThat(recording.names()).as("at least once: b is delivered twice").containsExactly("a", "b", "b");
        assertThat(idempotent.handled).as("an idempotent listener handles each event once").containsExactly("a", "b");
        assertThat(unpublished()).isZero();
    }

    @Test
    void aCrashBeforeMarkingRedeliversAndIdempotentListenersIgnoreIt() {
        publish("a");
        Idempotent idempotent = new Idempotent();
        relay(idempotent).deliverPending();
        // A crash after delivery but before the mark leaves the row unpublished.
        jdbc.sql("UPDATE platform_outbox SET published_at = NULL").update();

        relay(idempotent).deliverPending();

        assertThat(idempotent.deliveries).isEqualTo(2);
        assertThat(idempotent.handled).containsExactly("a");
        assertThat(unpublished()).isZero();
    }

    @Test
    void housekeepingRemovesOldPublishedEventsAndExpiredIdempotencyResponses() {
        publish("old");
        publish("pending");
        jdbc.sql("UPDATE platform_outbox SET published_at = :at WHERE payload->'data'->>'name' = 'old'")
                .param("at", java.sql.Timestamp.from(NOW.minus(Duration.ofDays(8)))).update();
        JdbcIdempotencyStore keys = new JdbcIdempotencyStore(jdbc);
        AccountId account = AccountId.random();
        keys.save(account, UUID.randomUUID(), new StoredResponse("0".repeat(64), 201, null), NOW.minus(Duration.ofDays(2)),
                Duration.ofHours(24));
        UUID live = UUID.randomUUID();
        keys.save(account, live, new StoredResponse("1".repeat(64), 201, null), NOW, Duration.ofHours(24));

        try (PlatformWorker worker = new PlatformWorker(relay(), keys, Duration.ofSeconds(1), Duration.ofDays(7),
                Clock.fixed(NOW, ZoneOffset.UTC))) {
            worker.housekeeping();
        }

        assertThat(jdbc.sql("SELECT payload->'data'->>'name' FROM platform_outbox").query(String.class).list())
                .containsExactly("pending");
        assertThat(jdbc.sql("SELECT idempotency_key FROM platform_idempotency_keys").query(UUID.class).list())
                .containsExactly(live);
    }

    private OutboxRelay relay(DomainEventListener... listeners) {
        return new OutboxRelay(jdbc, JsonMapper.builder().build(), List.of(listeners), Clock.fixed(NOW, ZoneOffset.UTC), 2);
    }

    private void publish(String name) {
        transactions.executeWithoutResult(status -> outbox.publish(event(name)));
    }

    private static DomainEvent event(String name) {
        WorkspaceId workspace = WorkspaceId.random();
        return DomainEvent.of("identity.workspace.created", NOW, workspace, Principal.SYSTEM, CorrelationId.random(),
                ResourceRef.of("WORKSPACE", workspace), Map.of("name", name));
    }

    private long unpublished() {
        return jdbc.sql("SELECT count(*) FROM platform_outbox WHERE published_at IS NULL").query(Long.class).single();
    }

    @SuppressWarnings("unchecked")
    private static String name(PublishedEvent event) {
        return (String) ((Map<String, Object>) event.envelope().get("data")).get("name");
    }

    private static DomainEventListener listener(String name, java.util.function.Consumer<PublishedEvent> body) {
        return new DomainEventListener() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public void on(PublishedEvent event) {
                body.accept(event);
            }
        };
    }

    private static final class Recording implements DomainEventListener {
        final List<PublishedEvent> events = new ArrayList<>();

        @Override
        public String name() {
            return "recording";
        }

        @Override
        public void on(PublishedEvent event) {
            events.add(event);
        }

        List<String> names() {
            return events.stream().map(OutboxRelayTest::name).toList();
        }

        List<Long> sequences() {
            return events.stream().map(PublishedEvent::sequence).toList();
        }
    }

    private static final class Idempotent implements DomainEventListener {
        final SeenEvents seen = new SeenEvents(100);
        final List<String> handled = new ArrayList<>();
        int deliveries;

        @Override
        public String name() {
            return "idempotent";
        }

        @Override
        public void on(PublishedEvent event) {
            deliveries++;
            if (seen.firstTime(event.eventId())) {
                handled.add(OutboxRelayTest.name(event));
            }
        }
    }
}
