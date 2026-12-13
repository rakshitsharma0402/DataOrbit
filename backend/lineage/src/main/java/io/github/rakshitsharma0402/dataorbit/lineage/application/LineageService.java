package io.github.rakshitsharma0402.dataorbit.lineage.application;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessControl;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEvent;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Permission;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ResourceRef;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.lineage.api.LineageEdgeView;
import io.github.rakshitsharma0402.dataorbit.lineage.api.LineageQueries;
import io.github.rakshitsharma0402.dataorbit.lineage.api.LineageRecorder;
import io.github.rakshitsharma0402.dataorbit.lineage.api.NewLineageEdge;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Records edges only inside an active transaction: the caller registers the target version in the
 * same transaction, so an edge never exists without its version, nor a version of a recorded
 * operation without its edge (book 5.14).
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
}
