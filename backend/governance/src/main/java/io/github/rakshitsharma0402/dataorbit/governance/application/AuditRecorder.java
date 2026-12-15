package io.github.rakshitsharma0402.dataorbit.governance.application;

import io.github.rakshitsharma0402.dataorbit.governance.api.AuditActions;
import io.github.rakshitsharma0402.dataorbit.governance.api.AuditEntry;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventListener;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PublishedEvent;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * The audit recorder (specification 02, section 2.11): an outbox listener that records every audited
 * event once. The outbox delivers at least once; the unique event ID makes a repeat a no-op. A
 * failure leaves the event unpublished, so it is delivered again.
 */
public final class AuditRecorder implements DomainEventListener {

    private final AuditRepository repository;
    private final Clock clock;

    public AuditRecorder(AuditRepository repository, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public String name() {
        return "governance-audit";
    }

    @Override
    public void on(PublishedEvent event) {
        if (AuditActions.isAudited(event.type())) {
            repository.record(entry(event), clock.instant());
        }
    }

    /** The audit entry of an event's envelope (specification 05, section 5.2). */
    static AuditEntry entry(PublishedEvent event) {
        Map<String, Object> envelope = event.envelope();
        Map<?, ?> actor = envelope.get("actor") instanceof Map<?, ?> map ? map : Map.of("type", "SYSTEM");
        String actorType = "ACCOUNT".equals(actor.get("type")) ? "ACCOUNT" : "SYSTEM";
        AccountId account = "ACCOUNT".equals(actorType) ? AccountId.parse((String) actor.get("id")) : null;
        Map<?, ?> subject = envelope.get("subject") instanceof Map<?, ?> map ? map : null;
        @SuppressWarnings("unchecked")
        Map<String, Object> data = envelope.get("data") instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
        return new AuditEntry(0, event.eventId(), event.workspaceId(), actorType, account, event.type(),
                subject == null ? null : (String) subject.get("type"),
                subject == null ? null : (String) subject.get("id"),
                Instant.parse((String) envelope.get("occurredAt")), (String) envelope.get("correlationId"), data);
    }
}
