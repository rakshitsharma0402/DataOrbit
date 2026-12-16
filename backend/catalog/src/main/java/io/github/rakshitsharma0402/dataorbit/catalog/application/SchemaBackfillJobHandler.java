package io.github.rakshitsharma0402.dataorbit.catalog.application;

import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionView;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobHandler;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobKind;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobOutcome;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobRun;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobView;
import io.github.rakshitsharma0402.dataorbit.execution.api.Reconciliation;
import io.github.rakshitsharma0402.dataorbit.formats.api.DataFormatProvider;
import io.github.rakshitsharma0402.dataorbit.formats.api.DataFormats;
import io.github.rakshitsharma0402.dataorbit.formats.api.FormatReport;
import io.github.rakshitsharma0402.dataorbit.formats.api.RegisteredSchema;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaCommands;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The one-time {@code SCHEMA_BACKFILL} job the V1 data migration queues (specification 07, section 5,
 * step 8): it reads every available version of its workspace that has no schema (only versions
 * migrated from V1 have none) through its format provider and records the detected schema.
 *
 * <p>Each version is read outside any transaction, then one short transaction registers the schema and
 * sets it on the version only while the version still has none. A version already handled is skipped
 * by its query, so a retry carries on where an attempt stopped. Nothing is written to storage, so there
 * is never an output to remove. A version whose bytes cannot be read, or no longer validate, keeps no
 * schema; the job then fails with a retryable code after every other version is done, and the review
 * (or a later attempt) looks again.
 */
public final class SchemaBackfillJobHandler implements JobHandler {

    /** Failure code when at least one version could not be read or did not validate. */
    public static final String INCOMPLETE = "SCHEMA_BACKFILL_INCOMPLETE";

    private static final Logger LOG = LoggerFactory.getLogger(SchemaBackfillJobHandler.class);
    private static final int PAGE = 100;

    private final CatalogRepository repository;
    private final DataFormats formats;
    private final SchemaCommands schemas;
    private final StorageService storage;
    private final TransactionTemplate transactions;

    public SchemaBackfillJobHandler(CatalogRepository repository, DataFormats formats, SchemaCommands schemas,
            StorageService storage, TransactionTemplate transactions) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.formats = Objects.requireNonNull(formats, "formats");
        this.schemas = Objects.requireNonNull(schemas, "schemas");
        this.storage = Objects.requireNonNull(storage, "storage");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
    }

    @Override
    public JobKind kind() {
        return JobKind.SCHEMA_BACKFILL;
    }

    @Override
    public JobOutcome run(JobRun run) {
        if (!run.step("DETECTING_SCHEMAS")) {
            return JobOutcome.stopped();
        }
        int recorded = 0;
        int unreadable = 0;
        AssetVersionId after = null;
        while (true) {
            List<VersionView> page = repository.versionsWithoutSchema(run.job().workspaceId(), after, PAGE);
            if (page.isEmpty()) {
                break;
            }
            for (VersionView version : page) {
                if (run.stopRequested().isPresent()) {
                    return JobOutcome.stopped();
                }
                after = version.versionId();
                switch (backfill(run, version)) {
                    case RECORDED -> recorded++;
                    case UNREADABLE -> unreadable++;
                    case SKIPPED -> { }
                }
            }
        }
        LOG.info("Schema backfill recorded {} schemas; {} versions could not be read", recorded, unreadable);
        if (unreadable > 0) {
            return JobOutcome.failed(INCOMPLETE, unreadable + " migrated versions could not be read or did not"
                    + " validate; they keep no schema.", true);
        }
        return JobOutcome.succeeded(() -> { }, () -> true);
    }

    private Result backfill(JobRun run, VersionView version) {
        DataFormatProvider provider = formats.find(version.formatId()).orElse(null);
        if (provider == null) {
            return Result.UNREADABLE;
        }
        FormatReport report;
        try (StorageReadResult stored = storage.open(new StorageReadRequest(version.reference()))) {
            report = provider.validate(stored.stream(), provider.options(version.formatOptions()));
        } catch (IOException | RuntimeException e) {
            LOG.warn("A migrated version could not be read for its schema: {}", e.getClass().getSimpleName());
            return Result.UNREADABLE;
        }
        if (!report.valid() || report.schema().isEmpty()) {
            return Result.UNREADABLE;
        }
        Boolean recorded = transactions.execute(status -> {
            RegisteredSchema schema = schemas.register(run.context(), provider.formatId(), report.schema().orElseThrow());
            return repository.recordMissingSchema(version.versionId(), schema.schemaId());
        });
        return Boolean.TRUE.equals(recorded) ? Result.RECORDED : Result.SKIPPED;
    }

    /** Schemas are recorded one version per transaction and nothing is stored, so a retry is always safe. */
    @Override
    public Reconciliation reconcile(JobView job, int attempt, UUID attemptKey) {
        return Reconciliation.clean();
    }

    private enum Result { RECORDED, SKIPPED, UNREADABLE }
}
