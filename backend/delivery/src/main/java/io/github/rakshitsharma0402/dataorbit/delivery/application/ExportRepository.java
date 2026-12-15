package io.github.rakshitsharma0402.dataorbit.delivery.application;

import io.github.rakshitsharma0402.dataorbit.delivery.api.ExportView;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Page;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Persistence of exports, inside the caller's transaction. */
public interface ExportRepository {

    void insert(ExportView export);

    Optional<ExportView> find(WorkspaceId workspaceId, UUID exportId);

    Optional<ExportView> findByJob(JobId jobId);

    /** Where a completed export's file is. */
    Optional<StorageReference> reference(WorkspaceId workspaceId, UUID exportId);

    Page<ExportView> list(WorkspaceId workspaceId, AssetVersionId versionId, PageRequest page);

    /** {@code REQUESTED} to {@code COMPLETED}; true if exactly this row changed. */
    boolean complete(UUID exportId, StorageReference reference, long sizeBytes, String sha256, Instant at);

    /** {@code REQUESTED} to {@code FAILED}; true if exactly this row changed. */
    boolean fail(UUID exportId, String failureCode, Instant at);
}
