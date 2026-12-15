package io.github.rakshitsharma0402.dataorbit.observability.application;

import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventListener;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PublishedEvent;
import io.github.rakshitsharma0402.dataorbit.observability.domain.CounterChanges;
import io.github.rakshitsharma0402.dataorbit.observability.domain.CounterChanges.Change;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The overview projector (specification 02, section 2.13): an outbox listener that records the
 * counter changes of each counted event, once, and adds them to the daily counters in the same
 * short transaction. The counters can be emptied and rebuilt from the recorded changes.
 */
public final class OverviewProjection implements DomainEventListener {

    private final OverviewRepository repository;
    private final TransactionTemplate transactions;

    public OverviewProjection(OverviewRepository repository, TransactionTemplate transactions) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
    }

    @Override
    public String name() {
        return "observability-overview";
    }

    @Override
    public void on(PublishedEvent event) {
        if (event.workspaceId() == null) {
            return;
        }
        @SuppressWarnings("unchecked")
        Map<String, ?> data = event.envelope().get("data") instanceof Map<?, ?> map ? (Map<String, ?>) map : Map.of();
        List<Change> changes = CounterChanges.of(event.type(), event.subjectId(), data);
        if (changes.isEmpty()) {
            return;
        }
        Instant occurredAt = Instant.parse((String) event.envelope().get("occurredAt"));
        transactions.executeWithoutResult(status -> changes.forEach(change -> repository.apply(event.eventId(),
                event.workspaceId(), occurredAt.atZone(ZoneOffset.UTC).toLocalDate(), occurredAt, change)));
    }

    /** Empties the counters and rebuilds them from the recorded changes, in one transaction. */
    public void rebuild() {
        transactions.executeWithoutResult(status -> repository.rebuild());
    }
}
