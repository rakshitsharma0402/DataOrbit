package io.github.rakshitsharma0402.dataorbit.web.application;

import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionSummary;
import io.github.rakshitsharma0402.dataorbit.delivery.api.ExportDestination;
import io.github.rakshitsharma0402.dataorbit.delivery.api.ExportState;
import io.github.rakshitsharma0402.dataorbit.delivery.api.ExportView;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobState;
import java.time.Instant;

/** Request and response bodies of the delivery endpoints (#120). */
public final class DeliveryDtos {

    private DeliveryDtos() {
    }

    /** {@code POST .../versions/{versionNumber}/exports}; the destination defaults to {@code FILE}. */
    public record ExportRequest(ExportDestination destination) {
    }

    /**
     * An export. While {@code state} is {@code REQUESTED}, {@code jobState} says whether its job is
     * queued, running, retried, cancelled or failed.
     */
    public record Export(String exportId, String assetId, String assetName, String versionId, Integer versionNumber,
            ExportDestination destination, String filename, ExportState state, String jobId, JobState jobState,
            Long sizeBytes, String sha256, String failureCode, String createdBy, Instant createdAt,
            Instant finishedAt) {
        static Export of(ExportView view, VersionSummary version, JobState jobState) {
            return new Export(view.exportId().toString(), version == null ? null : version.assetId().toString(),
                    version == null ? null : version.assetName(), view.versionId().toString(),
                    version == null ? null : version.versionNumber(), view.destination(), view.filename(),
                    view.state(), view.jobId().toString(), jobState, view.sizeBytes(), view.sha256(),
                    view.failureCode(), view.createdBy() == null ? null : view.createdBy().toString(),
                    view.createdAt(), view.finishedAt());
        }
    }
}
