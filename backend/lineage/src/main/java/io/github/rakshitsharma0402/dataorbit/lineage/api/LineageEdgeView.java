package io.github.rakshitsharma0402.dataorbit.lineage.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A recorded lineage edge.
 *
 * @param edgeId            the edge
 * @param sourceVersion     the source version, or {@code null} for an external source
 * @param sourceLabel       the external source's label, or {@code null}
 * @param targetVersion     the version created
 * @param jobId             the job that created it
 * @param relation          how
 * @param pipelineVersionId the pipeline version, for {@code DERIVED_FROM}, otherwise {@code null}
 * @param nodeId            the pipeline node, for {@code DERIVED_FROM}, otherwise {@code null}
 * @param recordedAt        when it was recorded
 */
public record LineageEdgeView(UUID edgeId, AssetVersionId sourceVersion, String sourceLabel,
        AssetVersionId targetVersion, JobId jobId, LineageRelation relation, UUID pipelineVersionId, String nodeId,
        Instant recordedAt) {

    public LineageEdgeView {
        Objects.requireNonNull(edgeId, "edgeId");
        Objects.requireNonNull(targetVersion, "targetVersion");
        Objects.requireNonNull(jobId, "jobId");
        Objects.requireNonNull(relation, "relation");
        Objects.requireNonNull(recordedAt, "recordedAt");
    }
}
