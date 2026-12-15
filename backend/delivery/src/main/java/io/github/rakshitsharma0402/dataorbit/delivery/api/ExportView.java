package io.github.rakshitsharma0402.dataorbit.delivery.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One export (specification 03, section 4: {@code delivery_exports}).
 *
 * @param exportId    the export
 * @param workspaceId its workspace
 * @param versionId   the exported asset version
 * @param destination where it is delivered
 * @param filename    the safe file name it is delivered under
 * @param state       what it delivered
 * @param jobId       its {@code EXPORT} job
 * @param sizeBytes   the delivered size, once completed
 * @param sha256      the delivered SHA-256, once completed
 * @param failureCode why it failed, once failed
 * @param createdBy   who requested it, or {@code null}
 * @param createdAt   when it was requested
 * @param finishedAt  when it completed or failed
 */
public record ExportView(UUID exportId, WorkspaceId workspaceId, AssetVersionId versionId,
        ExportDestination destination, String filename, ExportState state, JobId jobId, Long sizeBytes, String sha256,
        String failureCode, AccountId createdBy, Instant createdAt, Instant finishedAt) {

    public ExportView {
        Objects.requireNonNull(exportId, "exportId");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(versionId, "versionId");
        Objects.requireNonNull(destination, "destination");
        Objects.requireNonNull(filename, "filename");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(jobId, "jobId");
        Objects.requireNonNull(createdAt, "createdAt");
    }
}
