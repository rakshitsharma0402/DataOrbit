package io.github.rakshitsharma0402.dataorbit.lineage.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The lineage of one version up to a depth: every recorded edge reached from the root, each edge
 * once. Only the root's workspace is ever read.
 *
 * @param root      the version the graph starts from
 * @param direction which way it was followed
 * @param depth     how many edges away from the root it was followed
 * @param edges     the edges reached, nearest first
 * @param truncated whether more edges exist within the depth than {@link LineageQueries#MAX_EDGES}
 */
public record LineageGraph(AssetVersionId root, LineageDirection direction, int depth, List<LineageEdgeView> edges,
        boolean truncated) {

    public LineageGraph {
        Objects.requireNonNull(root, "root");
        Objects.requireNonNull(direction, "direction");
        edges = List.copyOf(edges);
    }

    /** The root and every version that appears on an edge, in first-seen order. */
    public Set<AssetVersionId> versions() {
        Set<AssetVersionId> versions = new LinkedHashSet<>();
        versions.add(root);
        for (LineageEdgeView edge : edges) {
            if (edge.sourceVersion() != null) {
                versions.add(edge.sourceVersion());
            }
            versions.add(edge.targetVersion());
        }
        return versions;
    }
}
