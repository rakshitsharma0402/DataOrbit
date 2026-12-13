package io.github.rakshitsharma0402.dataorbit.ingestion.api;

import io.github.rakshitsharma0402.dataorbit.formats.api.FormatIssue;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * An ingestion request as recorded. Upload state, the job's state and the disposition are separate
 * dimensions; this view never merges them.
 *
 * @param requestId           the request
 * @param workspaceId         its workspace
 * @param connectorId         the source connector
 * @param assetId             the target asset: the existing one, or the ID a new asset is registered under
 * @param newAsset            whether the asset is registered by this ingestion
 * @param targetAssetName     the new asset's name, or {@code null} for an existing asset
 * @param originalFilename    the client's file name, or {@code null}
 * @param declaredSizeBytes   the declared size, or {@code null}
 * @param formatId            the format the bytes are checked against
 * @param formatOptions       the declared format options
 * @param uploadState         where the bytes are
 * @param sizeBytes           the staged size, or {@code null} before staging
 * @param sha256              the staged SHA-256, or {@code null} before staging
 * @param disposition         what became of them
 * @param jobId               the latest ingestion job, or {@code null} before submission
 * @param resultVersionId     the registered version, for {@code REGISTERED}
 * @param quarantineExpiresAt when quarantined bytes expire, or {@code null}
 * @param issues              the bounded format issues of a quarantined file, possibly empty; never content
 * @param issuesTruncated     whether more issues exist than are listed
 * @param createdAt           when it was initialized
 * @param updatedAt           when it last changed
 */
public record IngestionView(UUID requestId, WorkspaceId workspaceId, String connectorId, AssetId assetId,
        boolean newAsset, String targetAssetName, String originalFilename, Long declaredSizeBytes, String formatId,
        Map<String, String> formatOptions, UploadState uploadState, Long sizeBytes, String sha256,
        Disposition disposition, JobId jobId, AssetVersionId resultVersionId, Instant quarantineExpiresAt,
        List<FormatIssue> issues, boolean issuesTruncated, Instant createdAt, Instant updatedAt) {

    public IngestionView {
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(connectorId, "connectorId");
        Objects.requireNonNull(assetId, "assetId");
        Objects.requireNonNull(formatId, "formatId");
        formatOptions = formatOptions == null ? Map.of() : Map.copyOf(formatOptions);
        Objects.requireNonNull(uploadState, "uploadState");
        Objects.requireNonNull(disposition, "disposition");
        issues = issues == null ? List.of() : List.copyOf(issues);
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
    }
}
