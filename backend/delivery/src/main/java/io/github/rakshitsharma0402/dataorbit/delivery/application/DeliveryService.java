package io.github.rakshitsharma0402.dataorbit.delivery.application;

import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetView;
import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogErrors;
import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogQueries;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionContent;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionState;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionView;
import io.github.rakshitsharma0402.dataorbit.delivery.api.DeliveryErrors;
import io.github.rakshitsharma0402.dataorbit.delivery.api.DeliveryException;
import io.github.rakshitsharma0402.dataorbit.delivery.api.DeliveryQueries;
import io.github.rakshitsharma0402.dataorbit.delivery.api.Download;
import io.github.rakshitsharma0402.dataorbit.delivery.api.DownloadService;
import io.github.rakshitsharma0402.dataorbit.delivery.api.ExportCommands;
import io.github.rakshitsharma0402.dataorbit.delivery.api.ExportDestination;
import io.github.rakshitsharma0402.dataorbit.delivery.api.ExportState;
import io.github.rakshitsharma0402.dataorbit.delivery.api.ExportView;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobCommands;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobKind;
import io.github.rakshitsharma0402.dataorbit.execution.api.NewJob;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessControl;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEvent;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.KernelErrors;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Page;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Permission;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Principal;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ResourceRef;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectCondition;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectEvidence;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectInspectionRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Export requests, delivery history and verified downloads (book 5.15). A download reads the stored
 * object once to compare it with its recorded size and SHA-256 before anything is sent, so changed
 * bytes are refused with {@code STORED_OBJECT_CHANGED} instead of being served.
 */
public final class DeliveryService implements ExportCommands, DeliveryQueries, DownloadService {

    static final String EXPORT = "EXPORT";
    static final String ASSET_VERSION = "ASSET_VERSION";
    private static final Logger LOG = LoggerFactory.getLogger(DeliveryService.class);

    private final ExportRepository repository;
    private final CatalogQueries catalog;
    private final JobCommands jobs;
    private final StorageService storage;
    private final DomainEventPublisher events;
    private final AccessControl access;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public DeliveryService(ExportRepository repository, CatalogQueries catalog, JobCommands jobs, StorageService storage,
            DomainEventPublisher events, AccessControl access, TransactionTemplate transactions, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.jobs = Objects.requireNonNull(jobs, "jobs");
        this.storage = Objects.requireNonNull(storage, "storage");
        this.events = Objects.requireNonNull(events, "events");
        this.access = Objects.requireNonNull(access, "access");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    // ---- exports ----

    @Override
    public ExportView request(WorkspaceContext context, AssetId assetId, int versionNumber,
            ExportDestination destination) {
        access.require(context, Permission.EXPORT_CREATE);
        Objects.requireNonNull(destination, "destination");
        AssetView asset = catalog.findAsset(context, assetId);
        VersionView version = catalog.findVersion(context, assetId, versionNumber);
        requireAvailable(version);
        UUID exportId = UUID.randomUUID();
        String filename = VersionContent.filename(asset.name(), versionNumber, version.formatId());
        return transactions.execute(status -> {
            Instant now = now();
            JobId jobId = jobs.create(context, new NewJob(context.workspaceId(), JobKind.EXPORT, exportId,
                    Map.of(ExportJobHandler.EXPORT_ID, exportId.toString())));
            ExportView export = new ExportView(exportId, context.workspaceId(), version.versionId(), destination,
                    filename, ExportState.REQUESTED, jobId, null, null, null, accountOf(context), now, null);
            repository.insert(export);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("assetId", assetId.toString());
            data.put("versionId", version.versionId().toString());
            data.put("versionNumber", versionNumber);
            data.put("destination", destination.name());
            data.put("jobId", jobId.toString());
            events.publish(DomainEvent.of("delivery.export.requested", now, context.workspaceId(), context.principal(),
                    context.correlationId(), new ResourceRef(EXPORT, exportId), data));
            return export;
        });
    }

    @Override
    public Page<ExportView> list(WorkspaceContext context, AssetVersionId versionId, PageRequest page) {
        access.require(context, Permission.ASSET_READ);
        return repository.list(context.workspaceId(), versionId, page);
    }

    @Override
    public ExportView find(WorkspaceContext context, UUID exportId) {
        access.require(context, Permission.ASSET_READ);
        return repository.find(context.workspaceId(), exportId).orElseThrow(() -> exportNotFound(exportId));
    }

    // ---- downloads ----

    @Override
    public Download openVersion(WorkspaceContext context, AssetId assetId, int versionNumber) {
        access.require(context, Permission.ASSET_READ);
        VersionView version = catalog.findVersion(context, assetId, versionNumber);
        requireAvailable(version);
        verify(version.reference(), version.sizeBytes(), version.sha256(),
                new ResourceRef(ASSET_VERSION, version.versionId().value()));
        VersionContent content = catalog.openContent(context, assetId, versionNumber);
        served(context, new ResourceRef(ASSET_VERSION, version.versionId().value()), version.versionId(), null,
                content.sizeBytes());
        return new Download(content.stream(), content.sizeBytes(), content.sha256(), content.filename());
    }

    @Override
    public Download openExport(WorkspaceContext context, UUID exportId) {
        access.require(context, Permission.ASSET_READ);
        ExportView export = find(context, exportId);
        ResourceRef resource = new ResourceRef(EXPORT, exportId);
        if (export.state() != ExportState.COMPLETED) {
            throw new DeliveryException(DeliveryErrors.EXPORT_NOT_DOWNLOADABLE,
                    "The export has not completed, so there is nothing to download.", resource);
        }
        VersionView version = catalog.findVersion(context, export.versionId())
                .orElseThrow(() -> exportNotFound(exportId));
        if (version.state() != VersionState.AVAILABLE) {
            throw new DeliveryException(DeliveryErrors.EXPORT_NOT_DOWNLOADABLE,
                    "The exported version was deleted, so its export cannot be downloaded.", resource);
        }
        StorageReference reference = repository.reference(context.workspaceId(), exportId)
                .orElseThrow(() -> exportNotFound(exportId));
        verify(reference, export.sizeBytes(), export.sha256(), resource);
        StorageReadResult read;
        try {
            read = storage.open(new StorageReadRequest(reference));
        } catch (IOException e) {
            LOG.error("Could not open the file of export {}", exportId, e);
            throw unavailable(resource);
        }
        served(context, resource, export.versionId(), exportId, read.sizeBytes());
        return new Download(read.stream(), read.sizeBytes(), export.sha256(), export.filename());
    }

    /** Reads the stored object once and compares it with its record; nothing is sent when they differ. */
    private void verify(StorageReference reference, long sizeBytes, String sha256, ResourceRef resource) {
        ObjectEvidence evidence;
        try {
            evidence = storage.inspectObject(new ObjectInspectionRequest(reference));
        } catch (IOException e) {
            LOG.error("Could not inspect the stored bytes of {} {}", resource.type(), resource.id(), e);
            throw unavailable(resource);
        }
        if (evidence.condition() != ObjectCondition.FINALIZED
                || !Objects.equals(evidence.observedSizeBytes(), sizeBytes)
                || !sha256.equals(evidence.observedSha256())) {
            LOG.error("The stored bytes of {} {} do not match their record (condition {})", resource.type(),
                    resource.id(), evidence.condition());
            throw new DeliveryException(DeliveryErrors.STORED_OBJECT_CHANGED,
                    "The stored bytes no longer match their recorded size and SHA-256, so they are not sent."
                            + " Report the correlation ID.", resource);
        }
    }

    private void served(WorkspaceContext context, ResourceRef resource, AssetVersionId versionId, UUID exportId,
            long sizeBytes) {
        transactions.executeWithoutResult(status -> {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("versionId", versionId.toString());
            if (exportId != null) {
                data.put("exportId", exportId.toString());
            }
            data.put("sizeBytes", sizeBytes);
            events.publish(DomainEvent.of("delivery.download.served", now(), context.workspaceId(),
                    context.principal(), context.correlationId(), resource, data));
        });
    }

    private static void requireAvailable(VersionView version) {
        if (version.state() != VersionState.AVAILABLE) {
            throw new DeliveryException(CatalogErrors.VERSION_NOT_DOWNLOADABLE,
                    "Version " + version.versionNumber() + " was deleted and cannot be downloaded or exported.",
                    new ResourceRef(ASSET_VERSION, version.versionId().value()));
        }
    }

    private static DeliveryException exportNotFound(UUID exportId) {
        return new DeliveryException(DeliveryErrors.EXPORT_NOT_FOUND, "The export does not exist.",
                new ResourceRef(EXPORT, exportId));
    }

    private static DeliveryException unavailable(ResourceRef resource) {
        return new DeliveryException(KernelErrors.SERVICE_UNAVAILABLE,
                "The stored bytes cannot be read right now. Report the correlation ID.", resource);
    }

    private static AccountId accountOf(WorkspaceContext context) {
        return context.principal() instanceof Principal.AccountPrincipal account ? account.accountId() : null;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
