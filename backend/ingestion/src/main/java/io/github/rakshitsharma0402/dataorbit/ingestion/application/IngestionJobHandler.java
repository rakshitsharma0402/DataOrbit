package io.github.rakshitsharma0402.dataorbit.ingestion.application;

import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetCommands;
import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetState;
import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetType;
import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetVersionCommands;
import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetView;
import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogException;
import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogQueries;
import io.github.rakshitsharma0402.dataorbit.catalog.api.NewAsset;
import io.github.rakshitsharma0402.dataorbit.catalog.api.TierChoice;
import io.github.rakshitsharma0402.dataorbit.catalog.api.TierPolicy;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionRegistration;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionView;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobHandler;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobKind;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobOutcome;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobRun;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobView;
import io.github.rakshitsharma0402.dataorbit.execution.api.NewTask;
import io.github.rakshitsharma0402.dataorbit.execution.api.Reconciliation;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskCommands;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskType;
import io.github.rakshitsharma0402.dataorbit.formats.api.DataFormatProvider;
import io.github.rakshitsharma0402.dataorbit.formats.api.DataFormats;
import io.github.rakshitsharma0402.dataorbit.formats.api.FormatException;
import io.github.rakshitsharma0402.dataorbit.formats.api.FormatOptions;
import io.github.rakshitsharma0402.dataorbit.formats.api.FormatReport;
import io.github.rakshitsharma0402.dataorbit.formats.api.RegisteredSchema;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaCommands;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.Disposition;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.IngestionException;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.IngestionSettings;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.IngestionView;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.UploadState;
import io.github.rakshitsharma0402.dataorbit.ingestion.domain.IngestionRules;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.CorrelationId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEvent;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ResourceRef;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.lineage.api.LineageRecorder;
import io.github.rakshitsharma0402.dataorbit.quality.api.QualityEvaluation;
import io.github.rakshitsharma0402.dataorbit.quality.api.QualityEvaluator;
import io.github.rakshitsharma0402.dataorbit.quality.api.ReportView;
import io.github.rakshitsharma0402.dataorbit.lineage.api.NewLineageEdge;
import io.github.rakshitsharma0402.dataorbit.storage.api.AssetVersionObject;
import io.github.rakshitsharma0402.dataorbit.storage.api.JobArtifactObject;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectCondition;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectEvidence;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectInspectionRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectWriteRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectWriteResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedRemovalRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.WorkspaceObject;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The ingestion job (specification 02, section 2.5): validate the staged bytes with their format;
 * for a valid file, evaluate the asset's quality rules and profile it (in the validation pass for CSV,
 * in a second streaming pass for the other formats);
 * then copy the bytes, verified, to the attempt's asset version object or, for an invalid file, to the
 * attempt's quarantine artifact. All reads and writes happen outside any transaction; one finalize
 * transaction, run by execution together with the job's T5, registers the asset (when new), schema,
 * version, schema change, quality report and profile, lineage edge, request outcome, cleanup tasks and
 * events. Invalid content is not an operational failure: a quarantined file completes its job, and a
 * failing quality rule is a result, not a failed job.
 */
public final class IngestionJobHandler implements JobHandler {

    /** Job steps, recorded by execution (specification 04). */
    static final String VALIDATING = "VALIDATING";
    static final String EVALUATING_QUALITY = "EVALUATING_QUALITY";
    static final String CLASSIFYING = "CLASSIFYING";
    static final String STORING = "STORING";
    static final String QUARANTINING = "QUARANTINING";

    private static final Logger LOG = LoggerFactory.getLogger(IngestionJobHandler.class);

    private final IngestionRepository repository;
    private final CatalogQueries catalog;
    private final AssetCommands assets;
    private final AssetVersionCommands versions;
    private final DataFormats formats;
    private final SchemaCommands schemas;
    private final LineageRecorder lineage;
    private final QualityEvaluator quality;
    private final TaskCommands tasks;
    private final StorageService storage;
    private final TierPolicy tiers;
    private final DomainEventPublisher events;
    private final Clock clock;
    private final IngestionSettings settings;

    public IngestionJobHandler(IngestionRepository repository, CatalogQueries catalog, AssetCommands assets,
            AssetVersionCommands versions, DataFormats formats, SchemaCommands schemas, LineageRecorder lineage,
            QualityEvaluator quality, TaskCommands tasks, StorageService storage, TierPolicy tiers, DomainEventPublisher events, Clock clock,
            IngestionSettings settings) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.assets = Objects.requireNonNull(assets, "assets");
        this.versions = Objects.requireNonNull(versions, "versions");
        this.formats = Objects.requireNonNull(formats, "formats");
        this.schemas = Objects.requireNonNull(schemas, "schemas");
        this.lineage = Objects.requireNonNull(lineage, "lineage");
        this.quality = Objects.requireNonNull(quality, "quality");
        this.tasks = Objects.requireNonNull(tasks, "tasks");
        this.storage = Objects.requireNonNull(storage, "storage");
        this.tiers = Objects.requireNonNull(tiers, "tiers");
        this.events = Objects.requireNonNull(events, "events");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.settings = Objects.requireNonNull(settings, "settings");
    }

    @Override
    public JobKind kind() {
        return JobKind.INGESTION;
    }

    @Override
    public JobOutcome run(JobRun run) {
        WorkspaceContext context = run.context();
        JobView job = run.job();
        Optional<IngestionRecord> found = repository.find(context.workspaceId(), job.subjectId());
        if (found.isEmpty()) {
            return JobOutcome.failed("INGESTION_REQUEST_NOT_FOUND", "The ingestion request does not exist.", false);
        }
        IngestionRecord record = found.get();
        IngestionView request = record.view();
        if (request.uploadState() != UploadState.STAGED || request.disposition() != Disposition.NONE
                || !job.jobId().equals(request.jobId())) {
            return JobOutcome.failed("INGESTION_STATE_INVALID",
                    "The ingestion request is not waiting for this job.", false);
        }
        DataFormatProvider provider = formats.find(request.formatId()).orElse(null);
        if (provider == null) {
            return JobOutcome.failed("FORMAT_NOT_SUPPORTED", "The request's format is not available.", false);
        }
        FormatOptions options = provider.options(request.formatOptions());
        Optional<JobOutcome> targetProblem = checkTarget(context, request);
        if (targetProblem.isPresent()) {
            return targetProblem.get();
        }

        // Region 1: validate the staged bytes.
        if (!run.step(VALIDATING)) {
            return JobOutcome.stopped();
        }
        // A provider that reads records while it validates (CSV) feeds the quality rules and the profile
        // in the same pass; the evaluation counts only if the file turns out valid.
        QualityEvaluator.Session fused = provider.readsRecordsWhileValidating()
                ? quality.start(context, request.newAsset() ? null : request.assetId())
                : null;
        FormatReport report;
        try {
            report = fused == null ? provider.validate(openStaged(record, run), options)
                    : provider.validate(openStaged(record, run), options, fused);
        } catch (AttemptStream.StopRequested e) {
            return JobOutcome.stopped();
        } catch (IOException e) {
            return JobOutcome.failed("STAGED_READ_FAILED", "The staged content could not be read.", true);
        }
        if (run.stopRequested().isPresent()) {
            return JobOutcome.stopped();
        }
        if (!report.valid()) {
            return quarantine(run, record, report);
        }
        return store(run, record, provider, options, report, fused == null ? null : fused.finish());
    }

    private JobOutcome store(JobRun run, IngestionRecord record, DataFormatProvider provider, FormatOptions options,
            FormatReport report, QualityEvaluation fusedEvaluation) {
        WorkspaceContext context = run.context();
        IngestionView request = record.view();
        QualityEvaluation evaluation = fusedEvaluation;
        if (evaluation == null) {
            // Region 1, second pass: the asset's current rules and the profile, still before any write.
            if (!run.step(EVALUATING_QUALITY)) {
                return JobOutcome.stopped();
            }
            try {
                evaluation = quality.evaluate(context, request.newAsset() ? null : request.assetId(),
                        provider.openReader(openStaged(record, run), options));
            } catch (AttemptStream.StopRequested e) {
                return JobOutcome.stopped();
            } catch (IOException e) {
                return JobOutcome.failed("STAGED_READ_FAILED", "The staged content could not be read.", true);
            } catch (FormatException e) {
                // The file validated a moment ago; reading it again as records must not fail.
                return JobOutcome.failed("QUALITY_EVALUATION_FAILED",
                        "The content could not be read again for quality evaluation.", false);
            }
        }
        QualityEvaluation finalEvaluation = evaluation;
        if (!run.step(CLASSIFYING)) {
            return JobOutcome.stopped();
        }
        TierChoice tier = tiers.choose(request.sizeBytes());
        if (!run.step(STORING)) {
            return JobOutcome.stopped();
        }
        AssetVersionId versionId = new AssetVersionId(run.attemptKey());
        WorkspaceObject target = new AssetVersionObject(context.workspaceId().value(), request.assetId().value(),
                versionId.value());
        Copy copy = copy(run, record, target);
        if (copy.outcome() != null) {
            return copy.outcome();
        }
        ObjectWriteResult written = copy.written();
        Runnable finalizer = () -> {
            Instant now = now();
            AssetId assetId = request.assetId();
            if (request.newAsset()) {
                assets.register(context, new NewAsset(request.targetAssetName(), AssetType.DATASET, null, null,
                        List.of(), assetId));
            }
            RegisteredSchema schema = schemas.register(context, provider.formatId(), report.schema().orElseThrow());
            VersionView version = versions.register(context, assetId, new VersionRegistration(versionId,
                    written.reference(), written.sizeBytes(), written.sha256(), tier.tier(), tier.policyId(),
                    tier.policyRevision(), provider.formatId(), options.values(), schema.schemaId(), run.job().jobId()));
            if (version.versionNumber() > 1) {
                VersionView previous = catalog.findVersion(context, assetId, version.versionNumber() - 1);
                if (previous.schemaId() != null) {
                    schemas.recordChange(context, assetId.value(), previous.versionId().value(), previous.schemaId(),
                            versionId.value(), schema.schemaId());
                }
            }
            ReportView qualityReport = quality.record(context, versionId, run.job().jobId(), finalEvaluation);
            lineage.record(context, List.of(NewLineageEdge.ingested(
                    IngestionRules.sourceLabel(request.connectorId(), request.originalFilename()), versionId,
                    run.job().jobId())));
            if (!repository.markRegistered(context.workspaceId(), request.requestId(), run.job().jobId(), versionId, now)) {
                throw new IllegalStateException("the ingestion request changed before its outcome was recorded");
            }
            scheduleStagingCleanup(record, now);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("assetId", assetId.toString());
            data.put("versionId", versionId.toString());
            data.put("versionNumber", version.versionNumber());
            data.put("jobId", run.job().jobId().toString());
            data.put("records", report.records());
            data.put("qualityOutcome", qualityReport.outcome().name());
            publish(context, "ingestion.request.completed", request.requestId(), now, data);
        };
        return JobOutcome.succeeded(finalizer, () -> removeOwn(written.reference(), written.sizeBytes(), written.sha256()));
    }

    private JobOutcome quarantine(JobRun run, IngestionRecord record, FormatReport report) {
        WorkspaceContext context = run.context();
        IngestionView request = record.view();
        if (!run.step(QUARANTINING)) {
            return JobOutcome.stopped();
        }
        WorkspaceObject target = new JobArtifactObject(context.workspaceId().value(), run.job().jobId().value(),
                run.attemptKey(), IngestionRules.QUARANTINE_ARTIFACT);
        Copy copy = copy(run, record, target);
        if (copy.outcome() != null) {
            return copy.outcome();
        }
        ObjectWriteResult written = copy.written();
        Runnable finalizer = () -> {
            Instant now = now();
            Instant expiresAt = now.plus(settings.quarantineRetention());
            if (!repository.markQuarantined(context.workspaceId(), request.requestId(), run.job().jobId(),
                    written.reference(), expiresAt, report.issues(), report.issuesTruncated(), now)) {
                throw new IllegalStateException("the ingestion request changed before its outcome was recorded");
            }
            scheduleStagingCleanup(record, now);
            tasks.schedule(new NewTask(context.workspaceId(), TaskType.QUARANTINE_EXPIRY, request.requestId(),
                    written.reference().provider(), written.reference().objectKey(), written.sha256(), expiresAt));
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("jobId", run.job().jobId().toString());
            data.put("issueCount", report.issues().size());
            data.put("issuesTruncated", report.issuesTruncated());
            data.put("issueCodes", report.issues().stream().map(i -> i.code()).distinct().limit(20).toList());
            data.put("expiresAt", expiresAt.toString());
            publish(context, "ingestion.request.quarantined", request.requestId(), now, data);
        };
        return JobOutcome.succeeded(finalizer, () -> removeOwn(written.reference(), written.sizeBytes(), written.sha256()));
    }

    /** The result of copying the staged bytes: the verified copy, or the outcome that ends the attempt. */
    private record Copy(ObjectWriteResult written, JobOutcome outcome) {
    }

    /**
     * Copies the staged bytes to the attempt's object and verifies the copy against the staged size and
     * SHA-256. A stop between chunks or after the copy removes the attempt's own copy first.
     */
    private Copy copy(JobRun run, IngestionRecord record, WorkspaceObject target) {
        IngestionView request = record.view();
        ObjectWriteResult written;
        try (InputStream in = openStaged(record, run)) {
            written = storage.write(new ObjectWriteRequest(target, Math.max(1, request.sizeBytes())), in);
        } catch (AttemptStream.StopRequested e) {
            return new Copy(null, JobOutcome.stopped());
        } catch (IOException | RuntimeException e) {
            // write leaves no finalized object when it fails (ADR-0018): the evidence is clean.
            LOG.info("An ingestion copy failed: {}", e.getClass().getSimpleName());
            return new Copy(null, JobOutcome.failed("STORAGE_WRITE_FAILED", "The content could not be stored.", true));
        }
        if (written.sizeBytes() != request.sizeBytes() || !written.sha256().equals(request.sha256())) {
            // The staged bytes no longer match their record. Remove only the attempt's own copy.
            removeOwn(written.reference(), written.sizeBytes(), written.sha256());
            return new Copy(null, JobOutcome.uncertain("STAGED_OBJECT_CHANGED",
                    "The staged content no longer matches its recorded size and checksum; it was kept for review."));
        }
        if (run.stopRequested().isPresent()) {
            return new Copy(null, removeOwn(written.reference(), written.sizeBytes(), written.sha256())
                    ? JobOutcome.stopped()
                    : JobOutcome.uncertain("JOB_CANCEL_UNPROVEN", "A partial output could not be removed."));
        }
        return new Copy(written, null);
    }

    private InputStream openStaged(IngestionRecord record, JobRun run) throws IOException {
        StorageReadResult staged = storage.open(new StorageReadRequest(record.staged()));
        return new AttemptStream(staged.stream(), run, record.view().sizeBytes());
    }

    private Optional<JobOutcome> checkTarget(WorkspaceContext context, IngestionView request) {
        if (request.newAsset()) {
            Optional<AssetView> sameName = catalog.findLiveAssetByName(context, request.targetAssetName());
            if (sameName.isPresent() && !sameName.get().assetId().equals(request.assetId())) {
                return Optional.of(JobOutcome.failed("ASSET_NAME_TAKEN",
                        "Another asset of the workspace took the name first.", false));
            }
            return Optional.empty();
        }
        try {
            AssetView asset = catalog.findAsset(context, request.assetId());
            if (asset.state() == AssetState.ACTIVE) {
                return Optional.empty();
            }
        } catch (CatalogException e) {
            // reported below
        }
        return Optional.of(JobOutcome.failed("ASSET_NOT_FOUND", "The target asset no longer exists.", false));
    }

    private void scheduleStagingCleanup(IngestionRecord record, Instant now) {
        IngestionView request = record.view();
        tasks.schedule(new NewTask(request.workspaceId(), TaskType.STAGING_CLEANUP, request.requestId(),
                record.staged().provider(), record.staged().objectKey(), request.sha256(), now));
    }

    @Override
    public Reconciliation reconcile(JobView job, int attempt, UUID attemptKey) {
        WorkspaceContext context = WorkspaceContext.system(job.workspaceId(),
                new CorrelationId(job.jobId().value()));
        Optional<IngestionRecord> found = repository.find(job.workspaceId(), job.subjectId());
        if (found.isEmpty()) {
            return Reconciliation.uncertain("INGESTION_REQUEST_NOT_FOUND", "The ingestion request is missing.");
        }
        IngestionRecord record = found.get();
        IngestionView request = record.view();
        if (request.uploadState() != UploadState.STAGED || request.disposition() != Disposition.NONE) {
            return Reconciliation.uncertain("INGESTION_STATE_INVALID",
                    "The ingestion request already has an outcome or no staged content.");
        }
        try {
            ObjectEvidence staged = storage.inspectObject(new ObjectInspectionRequest(record.staged()));
            if (!matches(staged, request)) {
                return Reconciliation.uncertain("STAGED_OBJECT_CHANGED",
                        "The staged content is missing or changed; nothing was removed.");
            }
            AssetVersionId versionId = new AssetVersionId(attemptKey);
            if (catalog.findVersion(context, versionId).isPresent()) {
                return Reconciliation.uncertain("JOB_OUTPUT_REGISTERED",
                        "The attempt's version is registered but the request has no outcome.");
            }
            String provider = record.staged().provider();
            List<WorkspaceObject> outputs = List.of(
                    new AssetVersionObject(job.workspaceId().value(), request.assetId().value(), attemptKey),
                    new JobArtifactObject(job.workspaceId().value(), job.jobId().value(), attemptKey,
                            IngestionRules.QUARANTINE_ARTIFACT));
            for (WorkspaceObject output : outputs) {
                StorageReference reference = new StorageReference(provider, output.objectKey());
                ObjectEvidence evidence = storage.inspectObject(new ObjectInspectionRequest(reference));
                if (evidence.condition() == ObjectCondition.MISSING) {
                    continue;
                }
                // The attempt's own unregistered copy: its key names the attempt, and it must hold exactly
                // the staged bytes. Anything else is left for review.
                if (!matches(evidence, request)
                        || !removeOwn(reference, request.sizeBytes(), request.sha256())) {
                    return Reconciliation.uncertain("JOB_OUTPUT_UNPROVEN",
                            "An output of the attempt could not be proven to be its own copy; it was kept.");
                }
            }
            return Reconciliation.clean();
        } catch (IOException | RuntimeException e) {
            return Reconciliation.uncertain("RECONCILIATION_FAILED", "The evidence could not be read.");
        }
    }

    private static boolean matches(ObjectEvidence evidence, IngestionView request) {
        return evidence.condition() == ObjectCondition.FINALIZED
                && Objects.equals(evidence.observedSizeBytes(), request.sizeBytes())
                && request.sha256().equals(evidence.observedSha256());
    }

    /** Removes one of the attempt's own outputs with its measured evidence; true when it is gone. */
    private boolean removeOwn(StorageReference reference, long sizeBytes, String sha256) {
        try {
            storage.remove(new VerifiedRemovalRequest(reference, sizeBytes, sha256));
            return true;
        } catch (IOException | RuntimeException e) {
            LOG.warn("An attempt's output could not be removed: {}", e.getClass().getSimpleName());
            return false;
        }
    }

    private void publish(WorkspaceContext context, String type, UUID requestId, Instant now, Map<String, Object> data) {
        events.publish(DomainEvent.of(type, now, context.workspaceId(), context.principal(), context.correlationId(),
                new ResourceRef(IngestionException.INGESTION_REQUEST, requestId), data));
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
