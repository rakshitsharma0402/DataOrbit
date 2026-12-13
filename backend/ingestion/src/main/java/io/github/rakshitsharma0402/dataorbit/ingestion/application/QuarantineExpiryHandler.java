package io.github.rakshitsharma0402.dataorbit.ingestion.application;

import io.github.rakshitsharma0402.dataorbit.execution.api.MaintenanceTask;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskHandler;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskOutcome;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskType;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.Disposition;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.IngestionException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.CorrelationId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEvent;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Principal;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ResourceRef;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageException;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedRemovalRequest;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Removes a quarantined file when its retention window has passed (the task is due at the expiry), then
 * records {@code EXPIRED} with {@code ingestion.request.expired} in the transaction that completes the
 * task. Removal verifies the recorded size and SHA-256 first.
 */
public final class QuarantineExpiryHandler implements TaskHandler {

    private final IngestionRepository repository;
    private final StorageService storage;
    private final DomainEventPublisher events;
    private final Clock clock;

    public QuarantineExpiryHandler(IngestionRepository repository, StorageService storage, DomainEventPublisher events,
            Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.storage = Objects.requireNonNull(storage, "storage");
        this.events = Objects.requireNonNull(events, "events");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public TaskType type() {
        return TaskType.QUARANTINE_EXPIRY;
    }

    @Override
    public TaskOutcome handle(MaintenanceTask task) {
        Optional<IngestionRecord> found = repository.find(task.workspaceId(), task.subjectId());
        if (found.isEmpty()) {
            return TaskOutcome.blocked("The ingestion request of the quarantined file is missing.");
        }
        IngestionRecord record = found.get();
        StorageReference target = new StorageReference(task.targetProvider(), task.targetKey());
        if (record.view().disposition() != Disposition.QUARANTINED || !target.equals(record.quarantine())
                || !task.expectedSha256().equals(record.view().sha256())) {
            return TaskOutcome.blocked("The quarantined file does not match its record.");
        }
        if (record.view().quarantineExpiresAt().isAfter(clock.instant())) {
            return TaskOutcome.retry("The quarantined file has not expired yet.");
        }
        try {
            storage.remove(new VerifiedRemovalRequest(target, record.view().sizeBytes(), task.expectedSha256()));
        } catch (StorageException e) {
            return switch (e.failure()) {
                case CHECKSUM_MISMATCH, OBJECT_KEY_REJECTED ->
                        TaskOutcome.blocked("The quarantined file does not match its recorded evidence; it was kept.");
                default -> TaskOutcome.retry("The quarantined file could not be removed yet.");
            };
        } catch (IOException e) {
            return TaskOutcome.retry("The quarantined file could not be removed yet.");
        }
        return TaskOutcome.completed(() -> {
            Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
            if (!repository.markExpired(task.workspaceId(), task.subjectId(), target, now)) {
                throw new IllegalStateException("the quarantined request changed before it expired");
            }
            events.publish(DomainEvent.of("ingestion.request.expired", now, task.workspaceId(), Principal.SYSTEM,
                    new CorrelationId(task.taskId()), new ResourceRef(IngestionException.INGESTION_REQUEST,
                            task.subjectId()), Map.of("expiresAt", record.view().quarantineExpiresAt().toString())));
        });
    }
}
