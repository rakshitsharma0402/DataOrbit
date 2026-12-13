package io.github.rakshitsharma0402.dataorbit.web.application;

import io.github.rakshitsharma0402.dataorbit.extensions.api.ConnectorCapability;
import io.github.rakshitsharma0402.dataorbit.extensions.api.ConnectorDescriptor;
import io.github.rakshitsharma0402.dataorbit.extensions.api.ConnectorDirection;
import io.github.rakshitsharma0402.dataorbit.formats.api.FormatIssue;
import io.github.rakshitsharma0402.dataorbit.formats.api.IssueSeverity;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.Disposition;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.IngestionView;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.UploadState;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobState;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Request and response bodies of the {@code /api/v2} ingestion and connector endpoints. */
public final class IngestionDtos {

    private IngestionDtos() {
    }

    /** {@code POST /api/v2/workspaces/{workspaceId}/ingestion-requests}. */
    public record CreateIngestionRequest(String connectorId, String targetAssetId, String targetAssetName,
            String originalFilename, Long declaredSizeBytes, String formatId, Map<String, String> formatOptions) {
    }

    /** One format issue of a quarantined file: a stable code and fixed message, never file content. */
    public record ContentIssue(String code, IssueSeverity severity, String message, Long lineNumber) {
        static ContentIssue of(FormatIssue issue) {
            return new ContentIssue(issue.code(), issue.severity(), issue.message(), issue.lineNumber());
        }
    }

    /**
     * An ingestion request. Upload state, the job's state (see {@code jobId}) and the disposition are
     * three separate dimensions.
     */
    public record IngestionRequest(String requestId, String connectorId, String assetId, boolean newAsset,
            String targetAssetName, String originalFilename, Long declaredSizeBytes, String formatId,
            Map<String, String> formatOptions, UploadState uploadState, Long sizeBytes, String sha256,
            Disposition disposition, String jobId, JobState jobState, String resultVersionId,
            Instant quarantineExpiresAt, List<ContentIssue> issues, boolean issuesTruncated, Instant createdAt,
            Instant updatedAt) {
        static IngestionRequest of(IngestionView view) {
            return of(view, null);
        }

        /** The request with the current state of its job, if known. */
        static IngestionRequest of(IngestionView view, JobState jobState) {
            return new IngestionRequest(view.requestId().toString(), view.connectorId(), view.assetId().toString(),
                    view.newAsset(), view.targetAssetName(), view.originalFilename(), view.declaredSizeBytes(),
                    view.formatId(), view.formatOptions(), view.uploadState(), view.sizeBytes(), view.sha256(),
                    view.disposition(), view.jobId() == null ? null : view.jobId().toString(), jobState,
                    view.resultVersionId() == null ? null : view.resultVersionId().toString(),
                    view.quarantineExpiresAt(), view.issues().stream().map(ContentIssue::of).toList(),
                    view.issuesTruncated(), view.createdAt(), view.updatedAt());
        }
    }

    /** A connector and what it can do. */
    public record Connector(String connectorId, String displayName, int contractVersion, ConnectorDirection direction,
            List<ConnectorCapability> capabilities, List<String> configurationFields) {
        static Connector of(ConnectorDescriptor descriptor) {
            return new Connector(descriptor.connectorId(), descriptor.displayName(), descriptor.contractVersion(),
                    descriptor.direction(), descriptor.capabilities().stream().sorted().toList(),
                    descriptor.configurationFields());
        }
    }
}
