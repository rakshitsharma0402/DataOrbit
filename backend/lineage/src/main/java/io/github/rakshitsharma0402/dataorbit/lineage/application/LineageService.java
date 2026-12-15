package io.github.rakshitsharma0402.dataorbit.lineage.application;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessControl;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEvent;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.kernel.api.InvalidRequestException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Permission;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ResourceRef;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.lineage.api.LineageDirection;
import io.github.rakshitsharma0402.dataorbit.lineage.api.LineageEdgeView;
import io.github.rakshitsharma0402.dataorbit.lineage.api.LineageGraph;
import io.github.rakshitsharma0402.dataorbit.lineage.api.LineageQueries;
import io.github.rakshitsharma0402.dataorbit.lineage.api.LineageRecorder;
import io.github.rakshitsharma0402.dataorbit.lineage.api.NewLineageEdge;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Records edges only inside an active transaction: the caller registers the target version in the
 * same transaction, so an edge never exists without its version, nor a version of a recorded
 * operation without its edge (book 5.14). Queries read only the context's workspace.
 */
public final class LineageService implements LineageRecorder, LineageQueries {

    static final String ASSET_VERSION = "ASSET_VERSION";

    private final LineageRepository repository;
    private final DomainEventPublisher events;
    private final AccessControl access;
    private final Clock clock;

    public LineageService(LineageRepository repository, DomainEventPublisher events, AccessControl access, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.events = Objects.requireNonNull(events, "events");
        this.access = Objects.requireNonNull(access, "access");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public void record(WorkspaceContext context, List<NewLineageEdge> edges) {
        Objects.requireNonNull(context, "context");
        if (edges.isEmpty()) {
            return;
        }
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("lineage is recorded only inside the caller's finalize transaction");
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        for (NewLineageEdge edge : edges) {
            repository.insert(context.workspaceId(), UUID.randomUUID(), edge, now);
        }
        NewLineageEdge first = edges.getFirst();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("targetVersionIds", edges.stream().map(e -> e.targetVersion().toString()).distinct().toList());
        data.put("jobId", first.jobId().toString());
        data.put("relation", first.relation().name());
        data.put("edgeCount", edges.size());
        events.publish(DomainEvent.of("lineage.edges.recorded", now, context.workspaceId(), context.principal(),
                context.correlationId(), new ResourceRef(ASSET_VERSION, first.targetVersion().value()), data));
    }

    @Override
    public List<LineageEdgeView> sourcesOf(WorkspaceContext context, AssetVersionId versionId) {
        access.require(context, Permission.LINEAGE_READ);
        return repository.sourcesOf(context.workspaceId(), versionId);
    }

    @Override
    public LineageGraph graph(WorkspaceContext context, AssetVersionId versionId, LineageDirection direction,
            int depth) {
        access.require(context, Permission.LINEAGE_READ);
        Objects.requireNonNull(versionId, "versionId");
        Objects.requireNonNull(direction, "direction");
        if (depth < 1 || depth > MAX_DEPTH) {
            throw InvalidRequestException.field("depth", "OUT_OF_RANGE", "depth must be between 1 and " + MAX_DEPTH + ".");
        }
        List<LineageEdgeView> edges = new ArrayList<>();
        if (direction != LineageDirection.DOWNSTREAM) {
            edges.addAll(repository.walk(context.workspaceId(), versionId, true, depth, MAX_EDGES + 1));
        }
        if (direction != LineageDirection.UPSTREAM) {
            edges.addAll(repository.walk(context.workspaceId(), versionId, false, depth, MAX_EDGES + 1));
        }
        boolean truncated = edges.size() > MAX_EDGES;
        return new LineageGraph(versionId, direction, depth, truncated ? edges.subList(0, MAX_EDGES) : edges,
                truncated);
    }

    @Override
    public List<LineageEdgeView> recordedBy(WorkspaceContext context, JobId jobId) {
        access.require(context, Permission.LINEAGE_READ);
        return repository.recordedBy(context.workspaceId(), Objects.requireNonNull(jobId, "jobId"));
    }
}
