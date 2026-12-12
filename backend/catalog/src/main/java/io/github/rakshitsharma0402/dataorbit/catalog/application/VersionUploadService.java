package io.github.rakshitsharma0402.dataorbit.catalog.application;

import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetState;
import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetVersionCommands;
import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetView;
import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogErrors;
import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogException;
import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogQueries;
import io.github.rakshitsharma0402.dataorbit.catalog.api.TierChoice;
import io.github.rakshitsharma0402.dataorbit.catalog.api.TierPolicy;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionContentInvalidException;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionRegistration;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionUpload;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionUploads;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionView;
import io.github.rakshitsharma0402.dataorbit.formats.api.DataFormatProvider;
import io.github.rakshitsharma0402.dataorbit.formats.api.DataFormats;
import io.github.rakshitsharma0402.dataorbit.formats.api.FormatOptions;
import io.github.rakshitsharma0402.dataorbit.formats.api.FormatReport;
import io.github.rakshitsharma0402.dataorbit.formats.api.RegisteredSchema;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaCommands;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessControl;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.InvalidRequestException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Permission;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.storage.api.AssetVersionObject;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectWriteRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectWriteResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageException;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageFailure;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedRemovalRequest;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Three regions, never a transaction across file I/O: (1) stream the bytes to a new workspace object
 * with counted size and SHA-256; (2) read them back through the format provider; (3) one short
 * transaction registers the schema, the version and the schema change. Bytes that do not become a
 * version are removed only with their measured size and SHA-256 (verified removal).
 */
public final class VersionUploadService implements VersionUploads {

    private static final Logger LOG = LoggerFactory.getLogger(VersionUploadService.class);

    private final AccessControl access;
    private final CatalogQueries queries;
    private final AssetVersionCommands versions;
    private final DataFormats formats;
    private final SchemaCommands schemas;
    private final StorageService storage;
    private final TierPolicy tiers;
    private final TransactionTemplate transactions;
    private final long maxBytes;

    public VersionUploadService(AccessControl access, CatalogQueries queries, AssetVersionCommands versions,
            DataFormats formats, SchemaCommands schemas, StorageService storage, TierPolicy tiers,
            TransactionTemplate transactions, long maxBytes) {
        this.access = Objects.requireNonNull(access, "access");
        this.queries = Objects.requireNonNull(queries, "queries");
        this.versions = Objects.requireNonNull(versions, "versions");
        this.formats = Objects.requireNonNull(formats, "formats");
        this.schemas = Objects.requireNonNull(schemas, "schemas");
        this.storage = Objects.requireNonNull(storage, "storage");
        this.tiers = Objects.requireNonNull(tiers, "tiers");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        if (maxBytes < 1) {
            throw new IllegalArgumentException("maxBytes must be positive");
        }
        this.maxBytes = maxBytes;
    }

    @Override
    public VersionView upload(WorkspaceContext context, AssetId assetId, VersionUpload upload, InputStream content)
            throws IOException {
        Objects.requireNonNull(content, "content");
        access.require(context, Permission.ASSET_WRITE);
        AssetView asset = queries.findAsset(context, assetId);
        if (asset.state() != AssetState.ACTIVE) {
            throw new CatalogException(CatalogErrors.ASSET_NOT_FOUND, "The asset does not exist.", null);
        }
        DataFormatProvider provider = formats.find(upload.formatId().toLowerCase(Locale.ROOT))
                .orElseThrow(() -> new CatalogException(CatalogErrors.FORMAT_NOT_SUPPORTED,
                        "The format must be csv, json, jsonl or parquet.", null));
        FormatOptions options;
        try {
            options = provider.options(upload.formatOptions());
        } catch (IllegalArgumentException e) {
            throw new InvalidRequestException("The format options are invalid: " + e.getMessage() + ".", java.util.List.of());
        }

        // Region 1: store the bytes.
        AssetVersionId versionId = AssetVersionId.random();
        ObjectWriteResult written;
        try (InputStream in = content) {
            written = storage.write(new ObjectWriteRequest(
                    new AssetVersionObject(context.workspaceId().value(), assetId.value(), versionId.value()), maxBytes),
                    in);
        } catch (StorageException e) {
            if (e.failure() == StorageFailure.SIZE_LIMIT_EXCEEDED) {
                throw new CatalogException(CatalogErrors.CONTENT_TOO_LARGE,
                        "The content is larger than " + maxBytes + " bytes.", null);
            }
            throw e;
        }
        boolean registered = false;
        try {
            if (upload.expectedSha256() != null && !upload.expectedSha256().equalsIgnoreCase(written.sha256())) {
                throw new CatalogException(CatalogErrors.CONTENT_CHECKSUM_MISMATCH,
                        "The content's SHA-256 does not match the one sent with it.", null);
            }

            // Region 2: check the bytes as they were stored.
            FormatReport report;
            try (StorageReadResult stored = storage.open(new StorageReadRequest(written.reference()))) {
                report = provider.validate(stored.stream(), options);
            }
            if (!report.valid()) {
                throw new VersionContentInvalidException(report.issues(), report.issuesTruncated());
            }
            TierChoice tier = tiers.choose(written.sizeBytes());

            // Region 3: register schema, version and schema change together.
            VersionView version = transactions.execute(status -> {
                RegisteredSchema schema = schemas.register(context, provider.formatId(), report.schema().orElseThrow());
                VersionView created = versions.register(context, assetId, new VersionRegistration(versionId,
                        written.reference(), written.sizeBytes(), written.sha256(), tier.tier(), tier.policyId(),
                        tier.policyRevision(), provider.formatId(), options.values(), schema.schemaId(), null));
                if (created.versionNumber() > 1) {
                    VersionView previous = queries.findVersion(context, assetId, created.versionNumber() - 1);
                    if (previous.schemaId() != null) {
                        schemas.recordChange(context, assetId.value(), previous.versionId().value(),
                                previous.schemaId(), versionId.value(), schema.schemaId());
                    }
                }
                return created;
            });
            registered = true;
            return version;
        } finally {
            if (!registered) {
                removeQuietly(written);
            }
        }
    }

    private void removeQuietly(ObjectWriteResult written) {
        try {
            storage.remove(new VerifiedRemovalRequest(written.reference(), written.sizeBytes(), written.sha256()));
        } catch (IOException | RuntimeException e) {
            // The object stays; it is never registered, so nothing refers to it. Logged without its key.
            LOG.warn("An unregistered upload could not be removed: {}", e.getClass().getSimpleName());
        }
    }
}
