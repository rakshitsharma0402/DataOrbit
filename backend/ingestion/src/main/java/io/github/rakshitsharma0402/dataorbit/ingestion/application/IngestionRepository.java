package io.github.rakshitsharma0402.dataorbit.ingestion.application;

import io.github.rakshitsharma0402.dataorbit.ingestion.api.UploadState;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Page;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import io.github.rakshitsharma0402.dataorbit.formats.api.FormatIssue;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence of ingestion requests. Every state change is conditional on the state it expects and
 * answers whether exactly one row changed (fenced claims, handbook chapter 11).
 */
public interface IngestionRepository {

    /** A new request in {@code INITIALIZED}. */
    record NewRequest(UUID requestId, WorkspaceId workspaceId, String connectorId, AssetId targetAssetId,
            String targetAssetName, AssetId newAssetId, String originalFilename, Long declaredSizeBytes,
            String formatId, Map<String, String> formatOptions, AccountId createdBy, Instant now) {
    }

    void insert(NewRequest request);

    Optional<IngestionRecord> find(WorkspaceId workspaceId, UUID requestId);

    /** The row, locked for the rest of the transaction. */
    Optional<IngestionRecord> lock(WorkspaceId workspaceId, UUID requestId);

    /** The workspace's requests, newest first, optionally in one upload state. */
    Page<IngestionRecord> list(WorkspaceId workspaceId, UploadState uploadState, PageRequest page);

    /** {@code INITIALIZED} to {@code UPLOADING} with the attempt and its run owner. */
    boolean claimUpload(WorkspaceId workspaceId, UUID requestId, UUID attemptId, UUID ownerRunId, Instant now);

    /** {@code UPLOADING} back to {@code INITIALIZED}, fenced on attempt and owner. */
    boolean releaseUpload(WorkspaceId workspaceId, UUID requestId, UUID attemptId, UUID ownerRunId, Instant now);

    /** {@code RECOVERY_REQUIRED} back to {@code INITIALIZED} after a review, fenced on the attempt. */
    boolean releaseRecoveryRequired(WorkspaceId workspaceId, UUID requestId, UUID attemptId, Instant now);

    /** {@code UPLOADING} to {@code RECOVERY_REQUIRED}, fenced on attempt and owner. */
    boolean markUploadRecoveryRequired(WorkspaceId workspaceId, UUID requestId, UUID attemptId, UUID ownerRunId,
            Instant now);

    /** {@code UPLOADING} to {@code STAGED} with the verified staged object, fenced on attempt and owner. */
    boolean commitStaged(WorkspaceId workspaceId, UUID requestId, UUID attemptId, UUID ownerRunId,
            StorageReference staged, long sizeBytes, String sha256, Instant now);

    /** Records the latest job of staged bytes that have no outcome yet. */
    boolean attachJob(WorkspaceId workspaceId, UUID requestId, JobId jobId, Instant now);

    /** {@code NONE} to {@code REGISTERED}, fenced on the job. */
    boolean markRegistered(WorkspaceId workspaceId, UUID requestId, JobId jobId, AssetVersionId versionId, Instant now);

    /** {@code NONE} to {@code QUARANTINED}, fenced on the job, with the bounded issue list. */
    boolean markQuarantined(WorkspaceId workspaceId, UUID requestId, JobId jobId, StorageReference quarantine,
            Instant expiresAt, List<FormatIssue> issues, boolean issuesTruncated, Instant now);

    /** {@code QUARANTINED} to {@code EXPIRED}, fenced on the quarantine object. */
    boolean markExpired(WorkspaceId workspaceId, UUID requestId, StorageReference quarantine, Instant now);

    /** {@code UPLOADING} rows whose claim belongs to another application run. */
    List<IngestionRecord> uploadsOwnedByOtherRuns(UUID currentRunId);
}
