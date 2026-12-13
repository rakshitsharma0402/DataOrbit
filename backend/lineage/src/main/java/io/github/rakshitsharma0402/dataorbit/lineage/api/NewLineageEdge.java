package io.github.rakshitsharma0402.dataorbit.lineage.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import java.util.Objects;
import java.util.UUID;

/**
 * One lineage edge to record, from a recorded operation only (book 5.14).
 *
 * @param sourceVersion     the source version, or {@code null} for an external source
 * @param sourceLabel       for an external source, a safe label such as the connector and original
 *                          filename (1 to 1,100 characters); {@code null} when {@code sourceVersion} is set
 * @param targetVersion     the version the operation created
 * @param jobId             the job that created it
 * @param relation          how the target came from the source
 * @param pipelineVersionId the pipeline version, for {@code DERIVED_FROM}
 * @param nodeId            the pipeline node, for {@code DERIVED_FROM}
 */
public record NewLineageEdge(AssetVersionId sourceVersion, String sourceLabel, AssetVersionId targetVersion,
        JobId jobId, LineageRelation relation, UUID pipelineVersionId, String nodeId) {

    public NewLineageEdge {
        Objects.requireNonNull(targetVersion, "targetVersion");
        Objects.requireNonNull(jobId, "jobId");
        Objects.requireNonNull(relation, "relation");
        if ((sourceVersion == null) == (sourceLabel == null)) {
            throw new IllegalArgumentException("exactly one of sourceVersion and sourceLabel must be set");
        }
        if (sourceLabel != null && (sourceLabel.isEmpty() || sourceLabel.length() > 1100)) {
            throw new IllegalArgumentException("sourceLabel must have 1 to 1100 characters");
        }
        if (targetVersion.equals(sourceVersion)) {
            throw new IllegalArgumentException("a version cannot be its own source");
        }
        if (relation == LineageRelation.INGESTED_FROM && sourceVersion != null) {
            throw new IllegalArgumentException("INGESTED_FROM needs an external source");
        }
        if (relation == LineageRelation.DERIVED_FROM
                && (sourceVersion == null || pipelineVersionId == null || nodeId == null)) {
            throw new IllegalArgumentException("DERIVED_FROM needs a source version, a pipeline version and a node");
        }
    }

    /** An {@code INGESTED_FROM} edge from an external source. */
    public static NewLineageEdge ingested(String sourceLabel, AssetVersionId targetVersion, JobId jobId) {
        return new NewLineageEdge(null, sourceLabel, targetVersion, jobId, LineageRelation.INGESTED_FROM, null, null);
    }
}
