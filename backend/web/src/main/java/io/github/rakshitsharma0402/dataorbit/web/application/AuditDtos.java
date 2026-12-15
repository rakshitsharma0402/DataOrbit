package io.github.rakshitsharma0402.dataorbit.web.application;

import io.github.rakshitsharma0402.dataorbit.governance.api.AuditEntry;
import io.github.rakshitsharma0402.dataorbit.governance.api.AuditPage;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Page;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Response bodies of the audit log endpoints (#121). */
public final class AuditDtos {

    private AuditDtos() {
    }

    /**
     * One audit record. {@code sequence} orders the log; {@code actorAccountId} is {@code null} for
     * the system; {@code details} holds the event's identifiers, states and counts, never content.
     */
    public record AuditRecord(long sequence, String eventId, String workspaceId, String actorType,
            String actorAccountId, String action, String resourceType, String resourceId, Instant occurredAt,
            String correlationId, Map<String, Object> details) {
        static AuditRecord of(AuditEntry entry) {
            return new AuditRecord(entry.sequence(), entry.eventId().toString(),
                    entry.workspaceId() == null ? null : entry.workspaceId().toString(), entry.actorType(),
                    entry.actorAccountId() == null ? null : entry.actorAccountId().toString(), entry.action(),
                    entry.resourceType(), entry.resourceId(), entry.occurredAt(), entry.correlationId(),
                    entry.details());
        }
    }

    /**
     * A page of audit records, newest first. {@code nextSequence} is the {@code afterSequence} that
     * returns only records added after this read.
     */
    public record AuditRecordPage(List<AuditRecord> items, Page.Metadata page, long nextSequence) {
        static AuditRecordPage of(AuditPage found) {
            return new AuditRecordPage(found.items().stream().map(AuditRecord::of).toList(), found.page(),
                    found.nextSequence());
        }
    }
}
