package io.github.rakshitsharma0402.dataorbit.delivery.application;

import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogQueries;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionState;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionView;
import io.github.rakshitsharma0402.dataorbit.delivery.api.ExportState;
import io.github.rakshitsharma0402.dataorbit.delivery.api.ExportView;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobHandler;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobKind;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobOutcome;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobRun;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobView;
import io.github.rakshitsharma0402.dataorbit.execution.api.Reconciliation;
import io.github.rakshitsharma0402.dataorbit.kernel.api.CorrelationId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEvent;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ResourceRef;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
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
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs {@code EXPORT} jobs (specification 02, section 2.12) in three regions: check the export and
 * the version, copy the version's bytes into an object owned by the attempt (counted and hashed while
 * streaming, outside any transaction) and compare them with the version's recorded size and SHA-256,
 * then finalize the export with the job's transition. Bytes that do not match are removed and the
 * export fails with {@code STORED_OBJECT_CHANGED}; nothing unverified is ever delivered.
 */
public final class ExportJobHandler implements JobHandler {

    /** The job parameter that names the export. */
    public static final String EXPORT_ID = "exportId";
    /** The artifact name of the delivered file within the attempt's objects. */
    public static final String ARTIFACT = "export";
    private static final Logger LOG = LoggerFactory.getLogger(ExportJobHandler.class);

    private final ExportRepository repository;
    private final CatalogQueries catalog;
    private final StorageService storage;
    private final DomainEventPublisher events;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public ExportJobHandler(ExportRepository repository, CatalogQueries catalog, StorageService storage,
            DomainEventPublisher events, TransactionTemplate transactions, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.storage = Objects.requireNonNull(storage, "storage");
        this.events = Objects.requireNonNull(events, "events");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public JobKind kind() {
        return JobKind.EXPORT;
    }

    @Override
    public JobOutcome run(JobRun run) {
        WorkspaceContext context = run.context();
        Optional<ExportView> found = repository.findByJob(run.job().jobId());
        if (found.isEmpty()) {
            return JobOutcome.failed("EXPORT_NOT_FOUND", "The export does not exist.", false);
        }
        ExportView export = found.get();
        if (export.state() != ExportState.REQUESTED) {
            return JobOutcome.failed("EXPORT_ALREADY_FINISHED", "The export already has an outcome.", false);
        }
        Optional<VersionView> source = catalog.findVersion(context, export.versionId());
        if (source.isEmpty() || source.get().state() != VersionState.AVAILABLE) {
            return fail(context, export, "VERSION_NOT_AVAILABLE",
                    "The exported version was deleted before the export ran.");
        }
        VersionView version = source.get();
        if (run.stopRequested().isPresent()) {
            return JobOutcome.stopped();
        }
        if (!run.step("EXPORTING")) {
            return JobOutcome.stopped();
        }

        JobArtifactObject target = new JobArtifactObject(context.workspaceId().value(), run.job().jobId().value(),
                run.attemptKey(), ARTIFACT);
        ObjectWriteResult written;
        try (StorageReadResult read = storage.open(new StorageReadRequest(version.reference()));
                InputStream counted = new Progress(read.stream(), version.sizeBytes(), run)) {
            written = storage.write(new ObjectWriteRequest(target, Math.max(1, version.sizeBytes())), counted);
        } catch (IOException | RuntimeException e) {
            LOG.warn("Export {} could not be written: {}", export.exportId(), e.getClass().getSimpleName());
            StorageReference reference = new StorageReference(version.reference().provider(), target.objectKey());
            return missing(reference) ? JobOutcome.failed("EXPORT_WRITE_FAILED",
                    "The export file could not be written; it is tried again.", true)
                    : JobOutcome.uncertain("EXPORT_OUTPUT_UNPROVEN",
                            "A partial export file may remain; it was kept for review.");
        }
        if (written.sizeBytes() != version.sizeBytes() || !written.sha256().equals(version.sha256())) {
            if (!removeOwn(written.reference(), written.sizeBytes(), written.sha256())) {
                return JobOutcome.uncertain("EXPORT_OUTPUT_UNPROVEN",
                        "The export file did not match and could not be removed; it was kept for review.");
            }
            LOG.error("The stored bytes of version {} do not match their record; export {} fails",
                    version.versionId(), export.exportId());
            return fail(context, export, "STORED_OBJECT_CHANGED",
                    "The version's stored bytes no longer match its recorded size and SHA-256.");
        }
        if (run.stopRequested().isPresent()) {
            return removeOwn(written.reference(), written.sizeBytes(), written.sha256()) ? JobOutcome.stopped()
                    : JobOutcome.uncertain("JOB_CANCEL_UNPROVEN", "The export file could not be removed.");
        }
        return JobOutcome.succeeded(() -> complete(context, export, written),
                () -> removeOwn(written.reference(), written.sizeBytes(), written.sha256()));
    }

    /** Inside the job's finalize transaction (T5). */
    private void complete(WorkspaceContext context, ExportView export, ObjectWriteResult written) {
        Instant now = now();
        if (!repository.complete(export.exportId(), written.reference(), written.sizeBytes(), written.sha256(), now)) {
            throw new IllegalStateException("the export is no longer waiting for its job");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("versionId", export.versionId().toString());
        data.put("destination", export.destination().name());
        data.put("sizeBytes", written.sizeBytes());
        data.put("sha256", written.sha256());
        data.put("jobId", export.jobId().toString());
        events.publish(DomainEvent.of("delivery.export.completed", now, context.workspaceId(), context.principal(),
                context.correlationId(), new ResourceRef(DeliveryService.EXPORT, export.exportId()), data));
    }

    /** Records a definite failure of the export itself, then fails the job without a retry. */
    private JobOutcome fail(WorkspaceContext context, ExportView export, String code, String diagnostic) {
        transactions.executeWithoutResult(status -> {
            Instant now = now();
            if (repository.fail(export.exportId(), code, now)) {
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("versionId", export.versionId().toString());
                data.put("failureCode", code);
                data.put("jobId", export.jobId().toString());
                events.publish(DomainEvent.of("delivery.export.failed", now, context.workspaceId(),
                        context.principal(), context.correlationId(),
                        new ResourceRef(DeliveryService.EXPORT, export.exportId()), data));
            }
        });
        return JobOutcome.failed(code, diagnostic, false);
    }

    /**
     * After a restart, or for a review: the attempt's file is either missing, or exactly the version's
     * bytes, which are then removed so the export can run again. Anything else is kept for review.
     */
    @Override
    public Reconciliation reconcile(JobView job, int attempt, UUID attemptKey) {
        WorkspaceContext context = WorkspaceContext.system(job.workspaceId(), new CorrelationId(job.jobId().value()));
        try {
            Optional<ExportView> export = repository.findByJob(job.jobId());
            if (export.isEmpty() || export.get().state() != ExportState.REQUESTED) {
                return Reconciliation.uncertain("EXPORT_ALREADY_FINISHED", "The export already has an outcome.");
            }
            Optional<VersionView> version = catalog.findVersion(context, export.get().versionId());
            if (version.isEmpty()) {
                return Reconciliation.uncertain("VERSION_NOT_AVAILABLE", "The exported version is missing.");
            }
            StorageReference reference = new StorageReference(version.get().reference().provider(),
                    new JobArtifactObject(job.workspaceId().value(), job.jobId().value(), attemptKey, ARTIFACT)
                            .objectKey());
            ObjectEvidence evidence = storage.inspectObject(new ObjectInspectionRequest(reference));
            if (evidence.condition() == ObjectCondition.MISSING) {
                return Reconciliation.clean();
            }
            boolean own = evidence.condition() == ObjectCondition.FINALIZED
                    && Objects.equals(evidence.observedSizeBytes(), version.get().sizeBytes())
                    && version.get().sha256().equals(evidence.observedSha256());
            if (own && removeOwn(reference, version.get().sizeBytes(), version.get().sha256())) {
                return Reconciliation.clean();
            }
            return Reconciliation.uncertain("EXPORT_OUTPUT_UNPROVEN",
                    "The attempt's export file could not be proven to be its own; it was kept.");
        } catch (IOException | RuntimeException e) {
            return Reconciliation.uncertain("RECONCILIATION_FAILED", "The evidence could not be read.");
        }
    }

    private boolean missing(StorageReference reference) {
        try {
            return storage.inspectObject(new ObjectInspectionRequest(reference)).condition() == ObjectCondition.MISSING;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private boolean removeOwn(StorageReference reference, long sizeBytes, String sha256) {
        try {
            storage.remove(new VerifiedRemovalRequest(reference, sizeBytes, sha256));
            return true;
        } catch (IOException | RuntimeException e) {
            LOG.warn("An export file could not be removed: {}", e.getClass().getSimpleName());
            return false;
        }
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    /** Reports the measured share of bytes copied, at most once per whole percent. */
    private static final class Progress extends FilterInputStream {

        private final long total;
        private final JobRun run;
        private long read;
        private int reported = -1;

        Progress(InputStream in, long total, JobRun run) {
            super(in);
            this.total = total;
            this.run = run;
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b >= 0) {
                count(1);
            }
            return b;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int n = super.read(buffer, offset, length);
            if (n > 0) {
                count(n);
            }
            return n;
        }

        private void count(int n) {
            read += n;
            if (total > 0) {
                int percent = (int) Math.min(100, read * 100 / total);
                if (percent != reported) {
                    reported = percent;
                    run.progress(percent);
                }
            }
        }
    }
}
