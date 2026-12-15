package io.github.rakshitsharma0402.dataorbit.web.application;

import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogQueries;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionView;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobQueries;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.InvalidRequestException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.lineage.api.LineageDirection;
import io.github.rakshitsharma0402.dataorbit.lineage.api.LineageEdgeView;
import io.github.rakshitsharma0402.dataorbit.lineage.api.LineageGraph;
import io.github.rakshitsharma0402.dataorbit.lineage.api.LineageQueries;
import io.github.rakshitsharma0402.dataorbit.web.application.LineageDtos.JobLineageBody;
import io.github.rakshitsharma0402.dataorbit.web.application.LineageDtos.LineageEdge;
import io.github.rakshitsharma0402.dataorbit.web.application.LineageDtos.LineageGraphBody;
import io.github.rakshitsharma0402.dataorbit.web.application.LineageDtos.LineageNode;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.ApiContract;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.CurrentSession;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Lineage of versions and run provenance (book 5.14, #119). Lineage reads only the path's
 * workspace; the nodes come from the catalog in one query, in any state, so deleted and purged
 * versions are shown as such.
 */
@RestController
@RequestMapping("/api/v2/workspaces/{workspaceId}")
public class LineageController {

    private static final Set<String> GRAPH_PARAMETERS = Set.of("direction", "depth");

    private final LineageQueries lineage;
    private final CatalogQueries catalog;
    private final JobQueries jobs;

    public LineageController(LineageQueries lineage, CatalogQueries catalog, JobQueries jobs) {
        this.lineage = lineage;
        this.catalog = catalog;
        this.jobs = jobs;
    }

    /**
     * The lineage graph of a version: {@code direction} {@code UPSTREAM}, {@code DOWNSTREAM} or
     * {@code BOTH} (default), {@code depth} 1 to 10 (default 5). At most 2,000 edges; a larger graph
     * is cut and {@code truncated} is true. Permissions asset.read and lineage.read.
     */
    @ApiContract(permission = "lineage.read", errors = {"INVALID_REQUEST", "WORKSPACE_NOT_FOUND", "ASSET_NOT_FOUND",
            "ASSET_VERSION_NOT_FOUND"})
    @GetMapping("/assets/{assetId}/versions/{versionNumber}/lineage")
    public LineageGraphBody graph(@PathVariable String workspaceId, @PathVariable String assetId,
            @PathVariable String versionNumber, @RequestParam(required = false) String direction,
            @RequestParam(required = false) String depth, HttpServletRequest request) {
        Params.rejectUnknown(request, GRAPH_PARAMETERS);
        WorkspaceContext context = context(request, workspaceId);
        LineageDirection way = direction == null ? LineageDirection.BOTH
                : Params.enumValue("direction", direction, LineageDirection.class);
        int levels = depth(depth);
        AssetId id = CatalogController.assetInPath(assetId);
        VersionView version = catalog.findVersion(context, id, CatalogController.versionInPath(id, versionNumber));
        LineageGraph graph = lineage.graph(context, version.versionId(), way, levels);
        return new LineageGraphBody(version.versionId().toString(), graph.direction(), graph.depth(),
                graph.truncated(), nodes(context, graph.versions()),
                graph.edges().stream().map(LineageEdge::of).toList());
    }

    /** Run provenance: the versions a job read and created, and its edges. Permissions job.read and lineage.read. */
    @ApiContract(permission = "lineage.read", errors = {"INVALID_REQUEST", "WORKSPACE_NOT_FOUND", "JOB_NOT_FOUND"})
    @GetMapping("/jobs/{jobId}/lineage")
    public JobLineageBody job(@PathVariable String workspaceId, @PathVariable String jobId,
            HttpServletRequest request) {
        WorkspaceContext context = context(request, workspaceId);
        JobId id = JobController.jobInPath(jobId);
        jobs.find(context, id);
        List<LineageEdgeView> edges = lineage.recordedBy(context, id);
        Set<AssetVersionId> versions = new LinkedHashSet<>();
        for (LineageEdgeView edge : edges) {
            if (edge.sourceVersion() != null) {
                versions.add(edge.sourceVersion());
            }
            versions.add(edge.targetVersion());
        }
        return new JobLineageBody(id.toString(), nodes(context, versions),
                edges.stream().map(LineageEdge::of).toList());
    }

    private List<LineageNode> nodes(WorkspaceContext context, Set<AssetVersionId> versions) {
        return catalog.summarize(context, versions).stream().map(LineageNode::of).toList();
    }

    private static int depth(String text) {
        if (text == null) {
            return LineageQueries.DEFAULT_DEPTH;
        }
        try {
            int depth = Integer.parseInt(text);
            if (depth >= 1 && depth <= LineageQueries.MAX_DEPTH) {
                return depth;
            }
        } catch (NumberFormatException e) {
            // falls through
        }
        throw InvalidRequestException.field("depth", "OUT_OF_RANGE",
                "depth must be a whole number from 1 to " + LineageQueries.MAX_DEPTH + ".");
    }

    private static WorkspaceContext context(HttpServletRequest request, String workspaceId) {
        return CurrentSession.workspace(request, Ids.workspaceInPath(workspaceId));
    }
}
