package io.github.rakshitsharma0402.dataorbit.catalog.application;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.support.TransactionOperations;

import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetChange;
import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetCommands;
import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetFilter;
import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetState;
import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetVersionCommands;
import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetView;
import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogErrors;
import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogException;
import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogQueries;
import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogSettings;
import io.github.rakshitsharma0402.dataorbit.catalog.api.DeletionResult;
import io.github.rakshitsharma0402.dataorbit.catalog.api.NewAsset;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionContent;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionRegistration;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionState;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionSummary;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionView;
import io.github.rakshitsharma0402.dataorbit.catalog.domain.CatalogRules;
import io.github.rakshitsharma0402.dataorbit.execution.api.MaintenanceTask;
import io.github.rakshitsharma0402.dataorbit.execution.api.NewTask;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskCommands;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskHandler;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskOutcome;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskType;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessControl;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.CorrelationId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DeletionGuard;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEvent;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.kernel.api.InvalidRequestException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.KernelErrors;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Page;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Permission;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Principal;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ResourceRef;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.storage.api.CleanupResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageException;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedRemovalRequest;

/**
 * The catalog's application service (specification 02, section 2.2): assets, versions, metadata
 * search, deletion with a retention window and the {@code VERSION_PURGE} task handler.
 *
 * <p>Every command checks its permission first, then runs in one short transaction together with its
 * outbox event. The purge handler removes bytes outside any transaction, through {@code storage-api}
 * with the recorded size and SHA-256; execution then commits the purge and the task together.
 */
public final class CatalogService implements AssetCommands, AssetVersionCommands, CatalogQueries, TaskHandler {

    private static final Logger LOG = LoggerFactory.getLogger(CatalogService.class);
    static final String ASSET = "ASSET";
    static final String ASSET_VERSION = "ASSET_VERSION";

    private final CatalogRepository repository;
    private final DomainEventPublisher events;
    private final AccessControl access;
    private final TaskCommands tasks;
    private final StorageService storage;
    private final List<DeletionGuard> guards;
    private final CatalogSettings settings;
    private final TransactionOperations transactions;
    private final Clock clock;

    public CatalogService(CatalogRepository repository, DomainEventPublisher events, AccessControl access,
            TaskCommands tasks, StorageService storage, List<DeletionGuard> guards, CatalogSettings settings,
            TransactionOperations transactions, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.events = Objects.requireNonNull(events, "events");
        this.access = Objects.requireNonNull(access, "access");
        this.tasks = Objects.requireNonNull(tasks, "tasks");
        this.storage = Objects.requireNonNull(storage, "storage");
        this.guards = List.copyOf(guards);
        this.settings = Objects.requireNonNull(settings, "settings");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    // --- Assets --------------------------------------------------------------------------------

    @Override
    public AssetView register(WorkspaceContext context, NewAsset asset) {
        access.require(context, Permission.ASSET_WRITE);
        String name = CatalogRules.name(asset.name());
        String description = CatalogRules.description(asset.description());
        List<String> tags = CatalogRules.tags(asset.tags());
        Instant now = now();
        AssetView created = new AssetView(asset.assetId() == null ? AssetId.random() : asset.assetId(), context.workspaceId(), name, asset.type(), description,
                asset.owner(), tags, AssetState.ACTIVE, null, 0, now, now, null);
        return transactions.execute(status -> {
            boolean inserted;
            try {
                inserted = repository.insertAsset(created, accountOf(context));
            } catch (org.springframework.dao.DataIntegrityViolationException e) {
                throw unknownOwner();
            }
            if (!inserted) {
                throw nameTaken();
            }
            repository.replaceTags(context.workspaceId(), created.assetId(), tags, now);
            publish("catalog.asset.registered", context, now, created.assetId(),
                    Map.of("name", name, "type", asset.type().name()));
            return created;
        });
    }

    @Override
    public AssetView update(WorkspaceContext context, AssetId assetId, Instant expectedUpdatedAt, AssetChange change) {
        access.require(context, Permission.ASSET_WRITE);
        Objects.requireNonNull(expectedUpdatedAt, "expectedUpdatedAt");
        String name = change.name() == null ? null : CatalogRules.name(change.name());
        String description = change.description() == null ? null
                : CatalogRules.description(change.description().orElse(null));
        List<String> tags = change.tags() == null ? null : CatalogRules.tags(change.tags());
        return transactions.execute(status -> {
            AssetView current = repository.lockAsset(context.workspaceId(), assetId)
                    .filter(a -> a.state() == AssetState.ACTIVE)
                    .orElseThrow(() -> assetNotFound(assetId));
            if (!current.updatedAt().equals(expectedUpdatedAt)) {
                throw new CatalogException(KernelErrors.STALE_RESOURCE,
                        "The asset changed since it was read. Reload it and try again.", ResourceRef.of(ASSET, assetId));
            }
            if (change.isEmpty()) {
                return current;
            }
            Instant now = later(now(), current.updatedAt());
            boolean updated;
            try {
                updated = repository.updateAsset(context.workspaceId(), assetId, expectedUpdatedAt,
                        name == null ? current.name() : name,
                        change.description() == null ? current.description() : description,
                        change.owner() == null ? current.owner() : change.owner().orElse(null),
                        now);
            } catch (DuplicateKeyException e) {
                throw nameTaken();
            } catch (org.springframework.dao.DataIntegrityViolationException e) {
                throw unknownOwner();
            }
            if (!updated) {
                throw new CatalogException(KernelErrors.STALE_RESOURCE,
                        "The asset changed since it was read. Reload it and try again.", ResourceRef.of(ASSET, assetId));
            }
            if (tags != null) {
                repository.replaceTags(context.workspaceId(), assetId, tags, now);
            }
            List<String> changed = new ArrayList<>();
            if (name != null) {
                changed.add("name");
            }
            if (change.description() != null) {
                changed.add("description");
            }
            if (change.owner() != null) {
                changed.add("owner");
            }
            if (tags != null) {
                changed.add("tags");
            }
            publish("catalog.asset.updated", context, now, assetId, Map.of("changed", changed));
            return repository.findAsset(context.workspaceId(), assetId).orElseThrow();
        });
    }

    @Override
    public DeletionResult requestDeletion(WorkspaceContext context, AssetId assetId) {
        access.require(context, Permission.ASSET_DELETE);
        return transactions.execute(status -> {
            repository.lockAsset(context.workspaceId(), assetId)
                    .filter(a -> a.state() == AssetState.ACTIVE)
                    .orElseThrow(() -> assetNotFound(assetId));
            List<VersionView> available = repository.availableVersions(context.workspaceId(), assetId);
            for (VersionView version : available) {
                requireNoGuardObjects(context, version);
            }
            Instant now = now();
            Instant purgeAfter = now.plus(settings.deletionRetention());
            for (VersionView version : available) {
                deleteVersion(context, version, now, purgeAfter);
            }
            if (!repository.markAssetDeleted(context.workspaceId(), assetId, accountOf(context), now)) {
                throw assetNotFound(assetId);
            }
            publish("catalog.asset.deleted", context, now, assetId,
                    Map.of("deletedVersions", available.size(), "purgeAfter", purgeAfter.toString()));
            return new DeletionResult(available.size(), purgeAfter);
        });
    }

    // --- Versions ------------------------------------------------------------------------------

    @Override
    public VersionView register(WorkspaceContext context, AssetId assetId, VersionRegistration registration) {
        access.require(context, Permission.ASSET_WRITE);
        return transactions.execute(status -> {
            repository.lockAsset(context.workspaceId(), assetId)
                    .filter(a -> a.state() == AssetState.ACTIVE)
                    .orElseThrow(() -> assetNotFound(assetId));
            int number = repository.nextVersionNumber(assetId);
            Instant now = now();
            try {
                repository.insertVersion(context.workspaceId(), assetId, number, registration, accountOf(context), now);
            } catch (DuplicateKeyException e) {
                throw new IllegalStateException("the stored object is already registered for another version", e);
            }
            repository.touchAsset(context.workspaceId(), assetId, now);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("assetId", assetId.toString());
            data.put("versionNumber", number);
            data.put("formatId", registration.formatId());
            data.put("sizeBytes", registration.sizeBytes());
            data.put("sha256", registration.sha256());
            data.put("tier", registration.tier().name());
            publish("catalog.asset-version.registered", context, now,
                    ResourceRef.of(ASSET_VERSION, registration.versionId()), data);
            return repository.findVersion(context.workspaceId(), registration.versionId()).orElseThrow();
        });
    }

    @Override
    public DeletionResult requestDeletion(WorkspaceContext context, AssetId assetId, int versionNumber) {
        access.require(context, Permission.ASSET_DELETE);
        return transactions.execute(status -> {
            repository.lockAsset(context.workspaceId(), assetId)
                    .filter(a -> a.state() == AssetState.ACTIVE)
                    .orElseThrow(() -> assetNotFound(assetId));
            VersionView version = repository.findVersion(context.workspaceId(), assetId, versionNumber)
                    .filter(v -> v.state() == VersionState.AVAILABLE)
                    .orElseThrow(() -> versionNotFound(assetId, versionNumber));
            requireNoGuardObjects(context, version);
            Instant now = now();
            Instant purgeAfter = now.plus(settings.deletionRetention());
            deleteVersion(context, version, now, purgeAfter);
            repository.touchAsset(context.workspaceId(), assetId, now);
            return new DeletionResult(1, purgeAfter);
        });
    }

    private void requireNoGuardObjects(WorkspaceContext context, VersionView version) {
        for (DeletionGuard guard : guards) {
            Optional<String> refusal = guard.refusal(context, version.versionId());
            if (refusal.isPresent()) {
                throw new CatalogException(CatalogErrors.VERSION_IN_USE,
                        "Version " + version.versionNumber() + " is still in use: " + refusal.get(),
                        ResourceRef.of(ASSET_VERSION, version.versionId()));
            }
        }
    }

    /** Marks one version deleted, schedules its purge and publishes the event; inside the caller's transaction. */
    private void deleteVersion(WorkspaceContext context, VersionView version, Instant now, Instant purgeAfter) {
        if (!repository.markVersionDeleted(version.versionId(), accountOf(context), now, purgeAfter)) {
            throw versionNotFound(version.assetId(), version.versionNumber());
        }
        StorageReference reference = version.reference();
        tasks.schedule(new NewTask(context.workspaceId(), TaskType.VERSION_PURGE, version.versionId().value(),
                reference.provider(), reference.objectKey(), version.sha256(), purgeAfter));
        publish("catalog.asset-version.deletion-requested", context, now,
                ResourceRef.of(ASSET_VERSION, version.versionId()),
                Map.of("assetId", version.assetId().toString(), "versionNumber", version.versionNumber(),
                        "purgeAfter", purgeAfter.toString()));
    }

    // --- Queries -------------------------------------------------------------------------------

    @Override
    public AssetView findAsset(WorkspaceContext context, AssetId assetId) {
        access.require(context, Permission.ASSET_READ);
        return repository.findAsset(context.workspaceId(), assetId).orElseThrow(() -> assetNotFound(assetId));
    }

    @Override
    public Optional<AssetView> findLiveAssetByName(WorkspaceContext context, String name) {
        access.require(context, Permission.ASSET_READ);
        return repository.findLiveAssetByName(context.workspaceId(), name.strip());
    }

    @Override
    public VersionView findVersion(WorkspaceContext context, AssetId assetId, int versionNumber) {
        access.require(context, Permission.ASSET_READ);
        return repository.findVersion(context.workspaceId(), assetId, versionNumber)
                .orElseThrow(() -> repository.findAsset(context.workspaceId(), assetId).isEmpty()
                        ? assetNotFound(assetId) : versionNotFound(assetId, versionNumber));
    }

    @Override
    public Optional<VersionView> findVersion(WorkspaceContext context, AssetVersionId versionId) {
        access.require(context, Permission.ASSET_READ);
        return repository.findVersion(context.workspaceId(), versionId);
    }

    @Override
    public List<VersionSummary> summarize(WorkspaceContext context, Collection<AssetVersionId> versionIds) {
        access.require(context, Permission.ASSET_READ);
        if (versionIds.size() > 5000) {
            throw new IllegalArgumentException("at most 5000 versions can be summarized at once");
        }
        return versionIds.isEmpty() ? List.of() : repository.summarize(context.workspaceId(), versionIds);
    }

    @Override
    public Optional<VersionView> latestVersion(WorkspaceContext context, AssetId assetId) {
        access.require(context, Permission.ASSET_READ);
        return repository.latestAvailable(context.workspaceId(), assetId);
    }

    @Override
    public Page<VersionView> versions(WorkspaceContext context, AssetId assetId, List<VersionState> states,
            PageRequest page) {
        access.require(context, Permission.ASSET_READ);
        if (repository.findAsset(context.workspaceId(), assetId).isEmpty()) {
            throw assetNotFound(assetId);
        }
        if (states.isEmpty()) {
            throw InvalidRequestException.field("state", "REQUIRED", "Give at least one version state.");
        }
        return repository.versions(context.workspaceId(), assetId, List.copyOf(states), page);
    }

    @Override
    public Page<AssetView> search(WorkspaceContext context, AssetFilter filter, PageRequest page) {
        access.require(context, Permission.ASSET_READ);
        AssetFilter checked = new AssetFilter(CatalogRules.searchText(filter.text()),
                filter.tag() == null ? null : CatalogRules.tagFilter(filter.tag()), filter.type(), filter.owner(),
                filter.state(), filter.createdFrom(), filter.createdTo(), filter.sort());
        if (checked.createdFrom() != null && checked.createdTo() != null
                && !checked.createdFrom().isBefore(checked.createdTo())) {
            throw InvalidRequestException.field("createdTo", "OUT_OF_RANGE", "createdTo must be after createdFrom.");
        }
        return repository.search(context.workspaceId(), checked, page);
    }

    @Override
    public List<String> tags(WorkspaceContext context) {
        access.require(context, Permission.ASSET_READ);
        return repository.tags(context.workspaceId());
    }

    @Override
    public VersionContent openContent(WorkspaceContext context, AssetId assetId, int versionNumber) {
        access.require(context, Permission.ASSET_READ);
        AssetView asset = repository.findAsset(context.workspaceId(), assetId).orElseThrow(() -> assetNotFound(assetId));
        VersionView version = repository.findVersion(context.workspaceId(), assetId, versionNumber)
                .orElseThrow(() -> versionNotFound(assetId, versionNumber));
        if (version.state() != VersionState.AVAILABLE) {
            throw new CatalogException(CatalogErrors.VERSION_NOT_DOWNLOADABLE,
                    "Version " + versionNumber + " was deleted and cannot be downloaded.",
                    ResourceRef.of(ASSET_VERSION, version.versionId()));
        }
        StorageReadResult read;
        try {
            read = storage.open(new StorageReadRequest(version.reference()));
        } catch (IOException e) {
            LOG.error("Could not open the stored bytes of asset version {}", version.versionId(), e);
            throw new CatalogException(KernelErrors.SERVICE_UNAVAILABLE,
                    "The version's bytes cannot be read right now. Report the correlation ID.",
                    ResourceRef.of(ASSET_VERSION, version.versionId()));
        }
        return new VersionContent(read.stream(), read.sizeBytes(), version.sha256(),
                CatalogRules.downloadFilename(asset.name(), versionNumber, version.formatId()));
    }

    // --- VERSION_PURGE -------------------------------------------------------------------------

    @Override
    public TaskType type() {
        return TaskType.VERSION_PURGE;
    }

    /**
     * Removes a deleted version's bytes once its window has passed, only when the stored object still
     * has the recorded size and SHA-256. A mismatch or a contradiction with the records blocks the
     * task and removes nothing.
     */
    @Override
    public TaskOutcome handle(MaintenanceTask task) {
        AssetVersionId versionId = new AssetVersionId(task.subjectId());
        Optional<VersionView> found = repository.findVersionForSystem(versionId);
        if (found.isEmpty()) {
            return TaskOutcome.blocked("The version to purge is not recorded.");
        }
        VersionView version = found.get();
        if (version.state() == VersionState.PURGED) {
            return TaskOutcome.completed(() -> { });
        }
        if (version.state() != VersionState.DELETED) {
            return TaskOutcome.blocked("The version is not deleted; its bytes are kept.");
        }
        StorageReference reference = version.reference();
        if (!reference.provider().equals(task.targetProvider()) || !reference.objectKey().equals(task.targetKey())
                || !version.sha256().equals(task.expectedSha256())) {
            return TaskOutcome.blocked("The task's target does not match the version's records; nothing was removed.");
        }
        Instant now = now();
        if (version.purgeAfter() == null || now.isBefore(version.purgeAfter())) {
            return TaskOutcome.retry("The retention window has not ended yet.");
        }
        CleanupResult result;
        try {
            result = storage.remove(new VerifiedRemovalRequest(reference, version.sizeBytes(), version.sha256()));
        } catch (StorageException e) {
            LOG.warn("Purge of asset version {} refused by storage: {}", versionId, e.failure());
            return TaskOutcome.blocked("Storage refused the removal (" + e.failure()
                    + "); the stored object is kept for review.");
        } catch (IOException e) {
            LOG.warn("Purge of asset version {} failed; it will be retried", versionId, e);
            return TaskOutcome.retry("The stored object could not be removed; it will be retried.");
        }
        return TaskOutcome.completed(() -> {
            Instant purgedAt = later(now(), version.purgeAfter());
            if (!repository.markVersionPurged(versionId, purgedAt)) {
                throw new IllegalStateException("the version changed while it was purged");
            }
            WorkspaceContext system = WorkspaceContext.system(version.workspaceId(), CorrelationId.random());
            publish("catalog.asset-version.purged", system, purgedAt, ResourceRef.of(ASSET_VERSION, versionId),
                    Map.of("assetId", version.assetId().toString(), "versionNumber", version.versionNumber(),
                            "objectWasPresent", result == CleanupResult.REMOVED));
        });
    }

    // --- Helpers -------------------------------------------------------------------------------

    private void publish(String type, WorkspaceContext context, Instant now, AssetId assetId, Map<String, Object> data) {
        publish(type, context, now, ResourceRef.of(ASSET, assetId), data);
    }

    private void publish(String type, WorkspaceContext context, Instant now, ResourceRef subject,
            Map<String, Object> data) {
        events.publish(DomainEvent.of(type, now, context.workspaceId(), context.principal(), context.correlationId(),
                subject, data));
    }

    /** Instants are stored with microsecond precision, so they are truncated before use. */
    private Instant now() {
        return clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
    }

    private static AccountId accountOf(WorkspaceContext context) {
        return context.principal() instanceof Principal.AccountPrincipal(AccountId accountId) ? accountId : null;
    }

    /** The clock's instant, but never before {@code floor}, so recorded instants only move forward. */
    private static Instant later(Instant now, Instant floor) {
        return now.isAfter(floor) ? now : floor.plusNanos(1000);
    }

    private static CatalogException nameTaken() {
        return new CatalogException(CatalogErrors.ASSET_NAME_TAKEN,
                "Another asset in this workspace already has this name.", null);
    }

    private static InvalidRequestException unknownOwner() {
        return InvalidRequestException.field("ownerAccountId", "UNKNOWN", "The owner account does not exist.");
    }

    static CatalogException assetNotFound(AssetId assetId) {
        return new CatalogException(CatalogErrors.ASSET_NOT_FOUND, "The asset does not exist.",
                ResourceRef.of(ASSET, assetId));
    }

    private static CatalogException versionNotFound(AssetId assetId, int versionNumber) {
        return new CatalogException(CatalogErrors.ASSET_VERSION_NOT_FOUND,
                "The asset has no version " + versionNumber + ".", ResourceRef.of(ASSET, assetId));
    }
}
