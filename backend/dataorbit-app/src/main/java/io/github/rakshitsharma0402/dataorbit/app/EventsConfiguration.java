package io.github.rakshitsharma0402.dataorbit.app;

import java.time.Clock;
import java.time.Duration;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventListener;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.kernel.api.IdempotencyStore;
import io.github.rakshitsharma0402.dataorbit.kernel.infrastructure.JdbcIdempotencyStore;
import io.github.rakshitsharma0402.dataorbit.kernel.infrastructure.JdbcOutbox;
import io.github.rakshitsharma0402.dataorbit.kernel.infrastructure.OutboxRelay;
import io.github.rakshitsharma0402.dataorbit.kernel.infrastructure.PlatformWorker;
import tools.jackson.databind.json.JsonMapper;

/**
 * Wires the kernel's event plumbing (specification 05, section 5): the transactional outbox every
 * domain publishes to, the relay that delivers committed events to the {@link DomainEventListener}
 * beans, the worker thread that runs it, and the idempotency store of the web layer.
 *
 * <p>{@code dataorbit.outbox.poll-interval} (default 250 ms) is the longest a committed event waits
 * when the wake-up after its commit is missed; {@code dataorbit.outbox.retention} (default 7 days)
 * is how long published events stay for diagnosis.
 */
@Configuration(proxyBeanMethods = false)
class EventsConfiguration {

    private static final int RELAY_BATCH_SIZE = 100;

    @Bean
    OutboxRelay outboxRelay(JdbcClient jdbc, ObjectProvider<DomainEventListener> listeners, Clock clock) {
        return new OutboxRelay(jdbc, JsonMapper.builder().build(), () -> listeners.orderedStream().toList(), clock,
                RELAY_BATCH_SIZE);
    }

    @Bean
    IdempotencyStore idempotencyStore(JdbcClient jdbc) {
        return new JdbcIdempotencyStore(jdbc);
    }

    @Bean(initMethod = "start", destroyMethod = "close")
    PlatformWorker platformWorker(OutboxRelay relay, IdempotencyStore idempotency, Clock clock,
            @Value("${dataorbit.outbox.poll-interval:250ms}") Duration pollInterval,
            @Value("${dataorbit.outbox.retention:7d}") Duration retention) {
        return new PlatformWorker(relay, idempotency, pollInterval, retention, clock);
    }

    /** The outbox wakes the worker after each commit that published events. */
    @Bean
    DomainEventPublisher domainEventPublisher(JdbcClient jdbc, ObjectProvider<PlatformWorker> worker) {
        return new JdbcOutbox(jdbc, JsonMapper.builder().build(), () -> worker.ifAvailable(PlatformWorker::wake));
    }
}
