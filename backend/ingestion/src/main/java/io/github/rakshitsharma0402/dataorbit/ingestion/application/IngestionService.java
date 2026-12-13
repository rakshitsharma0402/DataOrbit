package io.github.rakshitsharma0402.dataorbit.ingestion.application;

import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetState;
import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetView;
import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogErrors;
import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogException;
import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogQueries;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobCommands;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobKind;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobQueries;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobView;
import io.github.rakshitsharma0402.dataorbit.execution.api.NewJob;
import io.github.rakshitsharma0402.dataorbit.extensions.api.ConnectorRegistry;
import io.github.rakshitsharma0402.dataorbit.extensions.api.SourceConnector;
import io.github.rakshitsharma0402.dataorbit.extensions.api.SourceRequest;
import io.github.rakshitsharma0402.dataorbit.extensions.api.SourceStream;
import io.github.rakshitsharma0402.dataorbit.formats.api.DataFormatProvider;
import io.github.rakshitsharma0402.dataorbit.formats.api.DataFormats;
import io.github.rakshitsharma0402.dataorbit.formats.api.FormatOptions;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.Disposition;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.IngestionCommands;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.IngestionErrors;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.IngestionException;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.IngestionQueries;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.IngestionSettings;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.IngestionView;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.NewIngestion;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.UploadState;
import io.github.rakshitsharma0402.dataorbit.ingestion.domain.IngestionRules;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessControl;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEvent;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.kernel.api.FieldError;
import io.github.rakshitsharma0402.dataorbit.kernel.api.InvalidRequestException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Page;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Permission;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Principal;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ResourceRef;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.storage.api.IngestionUploadObject;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectEvidence;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectInspectionRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectWriteRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectWriteResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageException;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageFailure;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedRemovalRequest;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Initialize, upload and submit (specification 02, section 2.5). No transaction is ever held while
 * bytes move: the upload claims its attempt in one short transaction, streams outside any
 * transaction, and records {@code STAGED} in another.
 */
public final class IngestionService implements IngestionCommands, IngestionQueries {

    private static final Logger LOG = LoggerFactory.getLogger(IngestionService.class);

    private final AccessControl access;
    private final IngestionRepository repository;
    private final ConnectorRegistry connectors;
    private final CatalogQueries catalog;
    private final DataFormats formats;
    private final JobCommands jobs;
    private final JobQueries jobQueries;
    private final StorageService storage;
    private final DomainEventPublisher events;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final ApplicationRunId run;
    private final IngestionSettings settings;

    public IngestionService(AccessControl access, IngestionRepository repository, ConnectorRegistry connectors,
            CatalogQueries catalog, DataFormats formats, JobCommands jobs, JobQueries jobQueries,
            StorageService storage, DomainEventPublisher events, TransactionTemplate transactions, Clock clock,
            ApplicationRunId run, IngestionSettings settings) {
        this.access = Objects.requireNonNull(access, "access");
        this.repository = Objects.requireNonNull(repository, "repository");
        this.connectors = Objects.requireNonNull(connectors, "connectors");
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.formats = Objects.requireNonNull(formats, "formats");
        this.jobs = Objects.requireNonNull(jobs, "jobs");
        this.jobQueries = Objects.requireNonNull(jobQueries, "jobQueries");
        this.storage = Objects.requireNonNull(storage, "storage");
        this.events = Objects.requireNonNull(events, "events");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.run = Objects.requireNonNull(run, "run");
        this.settings = Objects.requireNonNull(settings, "settings");
    }

    @Override
    public IngestionView initialize(WorkspaceContext context, NewIngestion request) {
        access.require(context, Permission.INGESTION_CREATE);
        SourceConnector connector = connectors.source(request.connectorId())
                .orElseThrow(() -> InvalidRequestException.field("connectorId", "UNKNOWN",
                        "connectorId must name a source connector listed at /connectors."));
        List<FieldError> configurationErrors = connector.validateConfiguration(Map.of());
        if (!configurationErrors.isEmpty()) {
            throw new InvalidRequestException("The connector configuration is invalid.", configurationErrors);
        }
        String filename = IngestionRules.filename(request.originalFilename());
        Long declared = request.declaredSizeBytes();
        if (declared != null && declared < 0) {
            throw InvalidRequestException.field("declaredSizeBytes", "INVALID", "declaredSizeBytes must not be negative.");
        }
        if (declared != null && declared > settings.maxUploadBytes()) {
            throw new IngestionException(IngestionErrors.UPLOAD_TOO_LARGE,
                    "The upload is larger than " + settings.maxUploadBytes() + " bytes.", null);
        }
        DataFormatProvider provider = provider(request.formatId(), filename);
        FormatOptions options;
        try {
            options = provider.options(request.formatOptions());
        } catch (IllegalArgumentException e) {
            throw new InvalidRequestException("The format options are invalid: " + e.getMessage() + ".", List.of());
        }

        UUID requestId = UUID.randomUUID();
        AssetId targetAssetId = request.targetAssetId();
        String newName = null;
        AssetId newAssetId = null;
        if (targetAssetId != null) {
            if (request.targetAssetName() != null) {
                throw InvalidRequestException.field("targetAssetName", "NOT_ALLOWED",
                        "targetAssetName is only for a new asset; leave it out with targetAssetId.");
            }
            AssetView asset = catalog.findAsset(context, targetAssetId);
            if (asset.state() != AssetState.ACTIVE) {
                throw new CatalogException(CatalogErrors.ASSET_NOT_FOUND, "The asset does not exist.",
                        ResourceRef.of("ASSET", targetAssetId));
            }
        } else {
            newName = IngestionRules.assetName(request.targetAssetName(), filename);
            requireNameFree(context, newName);
            newAssetId = IngestionRules.newAssetId(requestId);
        }

        Instant now = now();
        String name = newName;
        AssetId assetForNew = newAssetId;
        transactions.executeWithoutResult(status -> {
            repository.insert(new IngestionRepository.NewRequest(requestId, context.workspaceId(),
                    connector.descriptor().connectorId(), targetAssetId, name, assetForNew, filename, declared,
                    provider.formatId(), options.values(), accountOf(context), now));
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("connectorId", connector.descriptor().connectorId());
            data.put("formatId", provider.formatId());
            data.put("assetId", (targetAssetId != null ? targetAssetId : assetForNew).toString());
            data.put("newAsset", targetAssetId == null);
            publish(context, "ingestion.request.initialized", requestId, now, data);
        });
        return find(context, requestId);
    }

    @Override
    public IngestionView upload(WorkspaceContext context, UUID requestId, InputStream content, String expectedSha256)
            throws IOException {
        Objects.requireNonNull(content, "content");
        access.require(context, Permission.INGESTION_CREATE);
        String expected = IngestionRules.expectedSha256(expectedSha256);
        IngestionRecord current = record(context, requestId);
        requireUploadable(current);
        SourceConnector connector = connectors.source(current.view().connectorId())
                .orElseThrow(() -> new IllegalStateException("the request's connector is not registered"));

        // Region 1: claim the attempt.
        UUID attempt = UUID.randomUUID();
        UUID owner = run.value();
        boolean claimed = Boolean.TRUE.equals(transactions.execute(
                status -> repository.claimUpload(context.workspaceId(), requestId, attempt, owner, now())));
        if (!claimed) {
            requireUploadable(record(context, requestId));
            throw conflict(requestId);
        }

        // Region 2: stream the bytes to the attempt's staging object, outside any transaction.
        ObjectWriteResult written;
        try (SourceStream source = connector.open(
                new SourceRequest(Map.of(), current.view().originalFilename(), content))) {
            written = storage.write(new ObjectWriteRequest(
                    new IngestionUploadObject(context.workspaceId().value(), requestId, attempt),
                    settings.maxUploadBytes()), source.content());
        } catch (IOException | RuntimeException failure) {
            throw settleFailedUpload(context, requestId, attempt, owner, failure);
        }

        Long declared = current.view().declaredSizeBytes();
        if (expected != null && !expected.equals(written.sha256())) {
            throw rejectWritten(context, requestId, attempt, owner, written, new CatalogException(
                    CatalogErrors.CONTENT_CHECKSUM_MISMATCH,
                    "The content's SHA-256 does not match the one sent with it.", resource(requestId)));
        }
        if (declared != null && declared != written.sizeBytes()) {
            throw rejectWritten(context, requestId, attempt, owner, written, new IngestionException(
                    IngestionErrors.UPLOAD_INCOMPLETE,
                    "The upload has " + written.sizeBytes() + " bytes, not the " + declared + " declared.", requestId));
        }

        // Region 3: record STAGED, fenced on the claim.
        try {
            boolean staged = Boolean.TRUE.equals(transactions.execute(status -> {
                Instant now = now();
                if (!repository.commitStaged(context.workspaceId(), requestId, attempt, owner, written.reference(),
                        written.sizeBytes(), written.sha256(), now)) {
                    return false;
                }
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("sizeBytes", written.sizeBytes());
                data.put("sha256", written.sha256());
                publish(context, "ingestion.upload.staged", requestId, now, data);
                return true;
            }));
            if (!staged) {
                throw new IllegalStateException("the upload claim was lost before STAGED was recorded");
            }
        } catch (RuntimeException failure) {
            markRecoveryRequired(context, requestId, attempt, owner, failure);
            throw recoveryRequired(requestId);
        }
        return find(context, requestId);
    }

    @Override
    public JobView submit(WorkspaceContext context, UUID requestId) {
        access.require(context, Permission.INGESTION_CREATE);
        JobId jobId = transactions.execute(status -> {
            IngestionRecord locked = repository.lock(context.workspaceId(), requestId)
                    .orElseThrow(() -> notFound(requestId));
            IngestionView view = locked.view();
            if (view.disposition() != Disposition.NONE) {
                throw new IngestionException(IngestionErrors.INGESTION_ALREADY_FINISHED,
                        "The ingestion request already has an outcome.", requestId);
            }
            if (view.uploadState() == UploadState.RECOVERY_REQUIRED) {
                throw recoveryRequired(requestId);
            }
            if (view.uploadState() != UploadState.STAGED) {
                throw new IngestionException(IngestionErrors.UPLOAD_INCOMPLETE,
                        "Upload the content before submitting the request.", requestId);
            }
            JobId created = jobs.create(context, new NewJob(context.workspaceId(), JobKind.INGESTION, requestId, Map.of()));
            if (!repository.attachJob(context.workspaceId(), requestId, created, now())) {
                throw new IllegalStateException("the request changed while it was locked");
            }
            return created;
        });
        return jobQueries.find(context, jobId);
    }

    @Override
    public IngestionView find(WorkspaceContext context, UUID requestId) {
        access.require(context, Permission.WORKSPACE_READ);
        return record(context, requestId).view();
    }

    @Override
    public Page<IngestionView> list(WorkspaceContext context, UploadState uploadState, PageRequest page) {
        access.require(context, Permission.WORKSPACE_READ);
        return repository.list(context.workspaceId(), uploadState, page).map(IngestionRecord::view);
    }

    private IngestionRecord record(WorkspaceContext context, UUID requestId) {
        return repository.find(context.workspaceId(), requestId).orElseThrow(() -> notFound(requestId));
    }

    private DataFormatProvider provider(String formatId, String filename) {
        if (formatId != null) {
            return formats.find(formatId.toLowerCase(Locale.ROOT)).orElseThrow(() -> new CatalogException(
                    CatalogErrors.FORMAT_NOT_SUPPORTED, "The format must be csv, json, jsonl or parquet.", null));
        }
        if (filename != null) {
            return formats.forFileName(filename).orElseThrow(() -> new CatalogException(
                    CatalogErrors.FORMAT_NOT_SUPPORTED,
                    "The format could not be detected from the file name; declare csv, json, jsonl or parquet.", null));
        }
        throw new CatalogException(CatalogErrors.FORMAT_NOT_SUPPORTED,
                "Declare the format: csv, json, jsonl or parquet.", null);
    }

    private void requireNameFree(WorkspaceContext context, String name) {
        if (catalog.findLiveAssetByName(context, name).isPresent()) {
            throw new CatalogException(CatalogErrors.ASSET_NAME_TAKEN,
                    "Another asset of the workspace already has this name.", null);
        }
    }

    private static void requireUploadable(IngestionRecord record) {
        UUID requestId = record.view().requestId();
        switch (record.view().uploadState()) {
            case INITIALIZED -> { }
            case RECOVERY_REQUIRED -> throw recoveryRequired(requestId);
            case UPLOADING, STAGED -> throw conflict(requestId);
        }
    }

    /**
     * {@code write} guarantees that a failed write leaves no finalized object (ADR-0018), so the
     * attempt provably left nothing behind and its claim is released. If releasing fails, the claim
     * waits for recovery.
     */
    private RuntimeException settleFailedUpload(WorkspaceContext context, UUID requestId, UUID attempt, UUID owner,
            Exception failure) {
        boolean released;
        try {
            released = Boolean.TRUE.equals(transactions.execute(
                    status -> repository.releaseUpload(context.workspaceId(), requestId, attempt, owner, now())));
        } catch (RuntimeException releaseFailure) {
            failure.addSuppressed(releaseFailure);
            released = false;
        }
        if (!released) {
            markRecoveryRequired(context, requestId, attempt, owner, failure);
            return recoveryRequired(requestId);
        }
        if (failure instanceof StorageException storageFailure
                && storageFailure.failure() == StorageFailure.SIZE_LIMIT_EXCEEDED) {
            return new IngestionException(IngestionErrors.UPLOAD_TOO_LARGE,
                    "The upload is larger than " + settings.maxUploadBytes() + " bytes.", requestId);
        }
        LOG.info("An upload did not complete and was released: {}", failure.getClass().getSimpleName());
        return new IngestionException(IngestionErrors.UPLOAD_INCOMPLETE,
                "The upload did not complete. Send the content again.", requestId);
    }

    /** Removes bytes that must not be staged (verified), then releases the claim. */
    private RuntimeException rejectWritten(WorkspaceContext context, UUID requestId, UUID attempt, UUID owner,
            ObjectWriteResult written, RuntimeException rejection) {
        try {
            storage.remove(new VerifiedRemovalRequest(written.reference(), written.sizeBytes(), written.sha256()));
        } catch (IOException | RuntimeException removalFailure) {
            rejection.addSuppressed(removalFailure);
            markRecoveryRequired(context, requestId, attempt, owner, rejection);
            return recoveryRequired(requestId);
        }
        try {
            if (Boolean.TRUE.equals(transactions.execute(
                    status -> repository.releaseUpload(context.workspaceId(), requestId, attempt, owner, now())))) {
                return rejection;
            }
        } catch (RuntimeException releaseFailure) {
            rejection.addSuppressed(releaseFailure);
        }
        markRecoveryRequired(context, requestId, attempt, owner, rejection);
        return recoveryRequired(requestId);
    }

    /** Best effort: if this fails too, the claim stays UPLOADING for startup recovery. */
    private void markRecoveryRequired(WorkspaceContext context, UUID requestId, UUID attempt, UUID owner,
            Exception failure) {
        try {
            transactions.executeWithoutResult(status -> {
                Instant now = now();
                if (repository.markUploadRecoveryRequired(context.workspaceId(), requestId, attempt, owner, now)) {
                    publish(context, "ingestion.upload.recovery-required", requestId, now,
                            Map.of("uploadAttemptId", attempt.toString()));
                }
            });
        } catch (RuntimeException markFailure) {
            failure.addSuppressed(markFailure);
        }
        LOG.warn("An upload needs recovery: {}", failure.getClass().getSimpleName());
    }

    @Override
    public IngestionView reviewDiscardUpload(WorkspaceContext context, UUID requestId) {
        access.require(context, Permission.JOB_REVIEW);
        IngestionRecord record = repository.find(context.workspaceId(), requestId)
                .orElseThrow(() -> new IngestionException(IngestionErrors.INGESTION_REQUEST_NOT_FOUND,
                        "The ingestion request does not exist.", requestId));
        if (record.view().uploadState() != UploadState.RECOVERY_REQUIRED || record.uploadAttemptId() == null) {
            throw new IngestionException(IngestionErrors.UPLOAD_CONFLICT,
                    "Only an upload that needs review can be discarded.", requestId);
        }
        UUID attempt = record.uploadAttemptId();
        StorageReference reference = new StorageReference(settings.storageProvider(),
                new IngestionUploadObject(context.workspaceId().value(), requestId, attempt).objectKey());
        long removedBytes;
        try {
            ObjectEvidence evidence = storage.inspectObject(new ObjectInspectionRequest(reference));
            switch (evidence.condition()) {
                case MISSING -> removedBytes = 0;
                case FINALIZED -> {
                    // The key names this attempt, so these are its bytes; remove exactly what was measured.
                    storage.remove(new VerifiedRemovalRequest(reference, evidence.observedSizeBytes(),
                            evidence.observedSha256()));
                    removedBytes = evidence.observedSizeBytes();
                }
                default -> throw new IngestionException(IngestionErrors.UPLOAD_RECOVERY_REQUIRED,
                        "The upload's staging evidence is still uncertain, so nothing was changed.", requestId);
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof IngestionException known) {
                throw known;
            }
            throw new IngestionException(IngestionErrors.UPLOAD_RECOVERY_REQUIRED,
                    "The upload's staging evidence could not be checked, so nothing was changed.", requestId);
        }
        Instant now = now();
        Boolean released = transactions.execute(status -> {
            if (!repository.releaseRecoveryRequired(context.workspaceId(), requestId, attempt, now)) {
                return false;
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("uploadAttemptId", attempt.toString());
            data.put("removedBytes", removedBytes);
            publish(context, "ingestion.upload.review-discarded", requestId, now, data);
            return true;
        });
        if (!Boolean.TRUE.equals(released)) {
            throw new IngestionException(IngestionErrors.UPLOAD_CONFLICT,
                    "The upload changed while it was being reviewed.", requestId);
        }
        return find(context, requestId);
    }

    private void publish(WorkspaceContext context, String type, UUID requestId, Instant now, Map<String, Object> data) {
        events.publish(DomainEvent.of(type, now, context.workspaceId(), context.principal(), context.correlationId(),
                resource(requestId), data));
    }

    private static ResourceRef resource(UUID requestId) {
        return new ResourceRef(IngestionException.INGESTION_REQUEST, requestId);
    }

    private static IngestionException notFound(UUID requestId) {
        return new IngestionException(IngestionErrors.INGESTION_REQUEST_NOT_FOUND, "The ingestion request does not exist.",
                requestId);
    }

    private static IngestionException conflict(UUID requestId) {
        return new IngestionException(IngestionErrors.UPLOAD_CONFLICT,
                "The request already has content or an upload in progress.", requestId);
    }

    private static IngestionException recoveryRequired(UUID requestId) {
        return new IngestionException(IngestionErrors.UPLOAD_RECOVERY_REQUIRED,
                "The upload's outcome is uncertain and waits for review; nothing was removed.", requestId);
    }

    private static AccountId accountOf(WorkspaceContext context) {
        return context.principal() instanceof Principal.AccountPrincipal account ? account.accountId() : null;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
