package io.github.rakshitsharma0402.dataorbit.ingestion;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import io.github.rakshitsharma0402.dataorbit.status.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.status.DatasetNotFoundException;
import io.github.rakshitsharma0402.dataorbit.status.DatasetUpload;
import io.github.rakshitsharma0402.dataorbit.status.NewDataset;
import io.github.rakshitsharma0402.dataorbit.status.StagedUpload;
import io.github.rakshitsharma0402.dataorbit.status.UploadClaim;
import io.github.rakshitsharma0402.dataorbit.status.UploadCommands;
import io.github.rakshitsharma0402.dataorbit.status.UploadConflictException;
import io.github.rakshitsharma0402.dataorbit.status.UploadState;

/** The UploadCommands rules in memory, with optional injected failures. The real adapter has its own tests. */
final class InMemoryUploadCommands implements UploadCommands {

    private static final Instant T = Instant.parse("2026-12-01T10:00:00Z");

    final Map<UUID, DatasetUpload> rows = new HashMap<>();
    RuntimeException failCommit;
    RuntimeException failRelease;
    RuntimeException failMark;

    @Override
    public void createInitialized(NewDataset dataset) {
        rows.put(dataset.datasetId(), new DatasetUpload(dataset.datasetId(), dataset.originalFilename(),
                dataset.declaredSizeBytes(), UploadState.INITIALIZED, null, null, null, T, T));
    }

    @Override
    public void claim(UploadClaim claim) {
        DatasetUpload row = existing(claim.datasetId());
        if (row.state() != UploadState.INITIALIZED || row.attemptId() != null) {
            throw new UploadConflictException(claim.datasetId());
        }
        put(row, UploadState.UPLOADING, claim, null);
    }

    @Override
    public void commitStaged(UploadClaim claim, StagedUpload staged) {
        if (failCommit != null) {
            throw failCommit;
        }
        put(owned(claim), UploadState.STAGED, claim, staged);
    }

    @Override
    public void release(UploadClaim claim) {
        if (failRelease != null) {
            throw failRelease;
        }
        DatasetUpload row = owned(claim);
        rows.put(row.datasetId(), new DatasetUpload(row.datasetId(), row.originalFilename(), row.declaredSizeBytes(),
                UploadState.INITIALIZED, null, null, null, row.createdAt(), T));
    }

    @Override
    public void markRecoveryRequired(UploadClaim claim) {
        if (failMark != null) {
            throw failMark;
        }
        put(owned(claim), UploadState.RECOVERY_REQUIRED, claim, null);
    }

    @Override
    public List<UploadClaim> findInterrupted(ApplicationRunId current) {
        return List.of();
    }

    @Override
    public Optional<DatasetUpload> find(UUID datasetId) {
        return Optional.ofNullable(rows.get(datasetId));
    }

    DatasetUpload row(UUID datasetId) {
        return existing(datasetId);
    }

    private DatasetUpload existing(UUID datasetId) {
        DatasetUpload row = rows.get(datasetId);
        if (row == null) {
            throw new DatasetNotFoundException(datasetId);
        }
        return row;
    }

    private DatasetUpload owned(UploadClaim claim) {
        DatasetUpload row = existing(claim.datasetId());
        if (row.state() != UploadState.UPLOADING || !Objects.equals(row.attemptId(), claim.attemptId())
                || !Objects.equals(row.owner(), claim.owner())) {
            throw new UploadConflictException(claim.datasetId());
        }
        return row;
    }

    private void put(DatasetUpload row, UploadState state, UploadClaim claim, StagedUpload staged) {
        rows.put(row.datasetId(), new DatasetUpload(row.datasetId(), row.originalFilename(), row.declaredSizeBytes(),
                state, claim.attemptId(), claim.owner(), staged, row.createdAt(), T));
    }
}
