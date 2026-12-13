package io.github.rakshitsharma0402.dataorbit.ingestion.application;

import io.github.rakshitsharma0402.dataorbit.execution.api.MaintenanceTask;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskHandler;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskOutcome;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskType;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.Disposition;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageException;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedRemovalRequest;
import java.io.IOException;
import java.util.Objects;
import java.util.Optional;

/**
 * Removes a staged upload once its retained copy (a registered version or the quarantine artifact) is
 * committed. The task exists only after that commit, because the finalize transaction schedules it;
 * the handler still checks the recorded outcome and removes only bytes whose size and SHA-256 match.
 */
public final class StagingCleanupHandler implements TaskHandler {

    private final IngestionRepository repository;
    private final StorageService storage;

    public StagingCleanupHandler(IngestionRepository repository, StorageService storage) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.storage = Objects.requireNonNull(storage, "storage");
    }

    @Override
    public TaskType type() {
        return TaskType.STAGING_CLEANUP;
    }

    @Override
    public TaskOutcome handle(MaintenanceTask task) {
        Optional<IngestionRecord> found = repository.find(task.workspaceId(), task.subjectId());
        if (found.isEmpty()) {
            return TaskOutcome.blocked("The ingestion request of the staged upload is missing.");
        }
        IngestionRecord record = found.get();
        StorageReference target = new StorageReference(task.targetProvider(), task.targetKey());
        Disposition disposition = record.view().disposition();
        if (disposition == Disposition.NONE || !target.equals(record.staged())
                || !task.expectedSha256().equals(record.view().sha256())) {
            return TaskOutcome.blocked("The staged upload has no committed retained copy or does not match its record.");
        }
        try {
            storage.remove(new VerifiedRemovalRequest(target, record.view().sizeBytes(), task.expectedSha256()));
            return TaskOutcome.completed(() -> { });
        } catch (StorageException e) {
            return switch (e.failure()) {
                case CHECKSUM_MISMATCH, OBJECT_KEY_REJECTED ->
                        TaskOutcome.blocked("The staged upload does not match its recorded evidence; it was kept.");
                default -> TaskOutcome.retry("The staged upload could not be removed yet.");
            };
        } catch (IOException e) {
            return TaskOutcome.retry("The staged upload could not be removed yet.");
        }
    }
}
