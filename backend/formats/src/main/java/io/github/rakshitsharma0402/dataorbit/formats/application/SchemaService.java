package io.github.rakshitsharma0402.dataorbit.formats.application;

import io.github.rakshitsharma0402.dataorbit.formats.api.RegisteredSchema;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaChange;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaCommands;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaDescriptor;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaQueries;
import io.github.rakshitsharma0402.dataorbit.formats.domain.SchemaCanon;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessControl;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEvent;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Permission;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ResourceRef;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Registers schemas (deduplicated by fingerprint per workspace and format) and records changes
 * between consecutive versions. Writes join the caller's transaction.
 */
public final class SchemaService implements SchemaCommands, SchemaQueries {

    static final String SCHEMA = "SCHEMA";

    private final SchemaRepository repository;
    private final DomainEventPublisher events;
    private final AccessControl access;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public SchemaService(SchemaRepository repository, DomainEventPublisher events, AccessControl access,
            TransactionTemplate transactions, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.events = Objects.requireNonNull(events, "events");
        this.access = Objects.requireNonNull(access, "access");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public RegisteredSchema register(WorkspaceContext context, String formatId, SchemaDescriptor schema) {
        access.require(context, Permission.ASSET_WRITE);
        String fingerprint = SchemaCanon.fingerprint(schema);
        return transactions.execute(status -> {
            Optional<RegisteredSchema> existing =
                    repository.findByFingerprint(context.workspaceId(), formatId, fingerprint);
            if (existing.isPresent()) {
                return existing.get();
            }
            Instant now = now();
            RegisteredSchema created = new RegisteredSchema(UUID.randomUUID(), context.workspaceId(), formatId,
                    fingerprint, schema, now);
            if (!repository.insertIfAbsent(created, SchemaCanon.canonicalJson(schema))) {
                // Registered concurrently: use that row.
                return repository.findByFingerprint(context.workspaceId(), formatId, fingerprint).orElseThrow();
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("formatId", formatId);
            data.put("fingerprint", fingerprint);
            data.put("columnCount", schema.fields().size());
            events.publish(DomainEvent.of("formats.schema.registered", now, context.workspaceId(),
                    context.principal(), context.correlationId(), new ResourceRef(SCHEMA, created.schemaId()), data));
            return created;
        });
    }

    @Override
    public Optional<SchemaChange> recordChange(WorkspaceContext context, UUID assetId, UUID fromVersionId,
            UUID fromSchemaId, UUID toVersionId, UUID toSchemaId) {
        access.require(context, Permission.ASSET_WRITE);
        if (fromSchemaId.equals(toSchemaId)) {
            return Optional.empty();
        }
        return transactions.execute(status -> {
            RegisteredSchema from = schemaOf(context, fromSchemaId);
            RegisteredSchema to = schemaOf(context, toSchemaId);
            Instant now = now();
            SchemaChange change = new SchemaChange(UUID.randomUUID(), assetId, fromVersionId, toVersionId,
                    fromSchemaId, toSchemaId, SchemaCanon.compare(from.schema(), to.schema()), now);
            repository.insertChange(context.workspaceId(), change);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("assetId", assetId.toString());
            data.put("fromVersionId", fromVersionId.toString());
            data.put("toVersionId", toVersionId.toString());
            data.put("fromSchemaId", fromSchemaId.toString());
            data.put("toSchemaId", toSchemaId.toString());
            data.put("added", change.summary().added().stream().map(f -> f.name()).toList());
            data.put("removed", change.summary().removed().stream().map(f -> f.name()).toList());
            data.put("retyped", change.summary().retyped().stream().map(r -> r.name()).toList());
            events.publish(DomainEvent.of("formats.schema.changed", now, context.workspaceId(), context.principal(),
                    context.correlationId(), new ResourceRef(SCHEMA, toSchemaId), data));
            return Optional.of(change);
        });
    }

    @Override
    public Optional<RegisteredSchema> find(WorkspaceContext context, UUID schemaId) {
        access.require(context, Permission.ASSET_READ);
        return repository.find(context.workspaceId(), schemaId);
    }

    @Override
    public Optional<SchemaChange> changeTo(WorkspaceContext context, UUID versionId) {
        access.require(context, Permission.ASSET_READ);
        return repository.changeTo(context.workspaceId(), versionId);
    }

    @Override
    public SchemaChange.Summary compare(WorkspaceContext context, UUID fromSchemaId, UUID toSchemaId) {
        access.require(context, Permission.ASSET_READ);
        return SchemaCanon.compare(schemaOf(context, fromSchemaId).schema(), schemaOf(context, toSchemaId).schema());
    }

    private RegisteredSchema schemaOf(WorkspaceContext context, UUID schemaId) {
        return repository.find(context.workspaceId(), schemaId)
                .orElseThrow(() -> new IllegalArgumentException("no such schema in this workspace"));
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
