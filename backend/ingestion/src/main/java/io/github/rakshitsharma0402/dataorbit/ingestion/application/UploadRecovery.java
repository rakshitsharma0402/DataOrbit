package io.github.rakshitsharma0402.dataorbit.ingestion.application;

import io.github.rakshitsharma0402.dataorbit.ingestion.api.IngestionException;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.IngestionSettings;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.CorrelationId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEvent;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Principal;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ResourceRef;
import io.github.rakshitsharma0402.dataorbit.storage.api.IngestionUploadObject;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectCondition;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectInspectionRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Objects;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Settles uploads that a previous application run left {@code UPLOADING} (V1 startup reconciliation,
 * kept). Run only while this run holds the runtime ownership lock, which proves the old owner is gone
 * (ADR-0002); elapsed time is never evidence. An attempt that finalized no object is released; any other
 * evidence becomes {@code RECOVERY_REQUIRED} with its bytes kept.
 */
public final class UploadRecovery {

    /** What a recovery pass did. */
    public record Report(int released, int recoveryRequired) {
    }

    private final IngestionRepository repository;
    private final StorageService storage;
    private final DomainEventPublisher events;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final ApplicationRunId run;
    private final IngestionSettings settings;

    public UploadRecovery(IngestionRepository repository, StorageService storage, DomainEventPublisher events,
            TransactionTemplate transactions, Clock clock, ApplicationRunId run, IngestionSettings settings) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.storage = Objects.requireNonNull(storage, "storage");
        this.events = Objects.requireNonNull(events, "events");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.run = Objects.requireNonNull(run, "run");
        this.settings = Objects.requireNonNull(settings, "settings");
    }

    public Report recoverAbandonedUploads() {
        int released = 0;
        int recovery = 0;
        for (IngestionRecord record : repository.uploadsOwnedByOtherRuns(run.value())) {
            var view = record.view();
            StorageReference reference = new StorageReference(settings.storageProvider(), new IngestionUploadObject(
                    view.workspaceId().value(), view.requestId(), record.uploadAttemptId()).objectKey());
            boolean nothingFinalized;
            try {
                nothingFinalized = storage.inspectObject(new ObjectInspectionRequest(reference)).condition()
                        == ObjectCondition.MISSING;
            } catch (IOException | RuntimeException e) {
                nothingFinalized = false;
            }
            Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
            if (nothingFinalized) {
                if (Boolean.TRUE.equals(transactions.execute(status -> repository.releaseUpload(view.workspaceId(),
                        view.requestId(), record.uploadAttemptId(), record.uploadOwnerRunId(), now)))) {
                    released++;
                }
                continue;
            }
            boolean marked = Boolean.TRUE.equals(transactions.execute(status -> {
                if (!repository.markUploadRecoveryRequired(view.workspaceId(), view.requestId(),
                        record.uploadAttemptId(), record.uploadOwnerRunId(), now)) {
                    return false;
                }
                events.publish(DomainEvent.of("ingestion.upload.recovery-required", now, view.workspaceId(),
                        Principal.SYSTEM, new CorrelationId(record.uploadAttemptId()),
                        new ResourceRef(IngestionException.INGESTION_REQUEST, view.requestId()),
                        Map.of("uploadAttemptId", record.uploadAttemptId().toString())));
                return true;
            }));
            if (marked) {
                recovery++;
            }
        }
        return new Report(released, recovery);
    }
}
