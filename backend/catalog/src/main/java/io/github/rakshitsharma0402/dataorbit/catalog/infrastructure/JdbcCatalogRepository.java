package io.github.rakshitsharma0402.dataorbit.catalog.infrastructure;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;

import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetFilter;
import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetState;
import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetType;
import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetView;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionRegistration;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionState;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionSummary;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionView;
import io.github.rakshitsharma0402.dataorbit.catalog.application.CatalogRepository;
import io.github.rakshitsharma0402.dataorbit.catalog.domain.CatalogRules;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Page;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageTier;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** {@link CatalogRepository} on the {@code catalog_} tables with plain SQL (ADR-0001). */
public final class JdbcCatalogRepository implements CatalogRepository {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<TreeMap<String, String>> OPTIONS = new TypeReference<>() {
    };

    private static final String ASSET_COLUMNS = """
            a.asset_id, a.workspace_id, a.name, a.asset_type, a.description, a.owner_account_id, a.state,
            a.created_at, a.updated_at, a.deleted_at,
            ARRAY(SELECT t.name FROM catalog_asset_tags at JOIN catalog_tags t ON t.tag_id = at.tag_id
                  WHERE at.asset_id = a.asset_id ORDER BY t.name) AS tags,
            (SELECT max(v.version_number) FROM catalog_asset_versions v
              WHERE v.asset_id = a.asset_id AND v.state = 'AVAILABLE') AS latest_version,
            (SELECT count(*) FROM catalog_asset_versions v
              WHERE v.asset_id = a.asset_id AND v.state = 'AVAILABLE') AS available_versions""";

    private static final String VERSION_COLUMNS = """
            v.version_id, v.asset_id, v.workspace_id, v.version_number, v.format_id, v.format_options::text AS options,
            v.schema_id, v.storage_provider, v.storage_object_key, v.size_bytes, v.sha256, v.storage_tier,
            v.policy_id, v.policy_revision, v.source_job_id, v.state, v.created_at, v.created_by, v.deleted_at,
            v.deleted_by, v.purge_after, v.purged_at""";

    private final JdbcClient jdbc;

    public JdbcCatalogRepository(JdbcClient jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    // --- Assets --------------------------------------------------------------------------------

    @Override
    public boolean insertAsset(AssetView asset, AccountId createdBy) {
        return jdbc.sql("""
                INSERT INTO catalog_assets (asset_id, workspace_id, name, asset_type, description, owner_account_id,
                        state, created_at, created_by, updated_at)
                VALUES (:id, :workspace, :name, :type, :description, :owner, 'ACTIVE', :now, :createdBy, :now)
                ON CONFLICT DO NOTHING
                """)
                .param("id", asset.assetId().value())
                .param("workspace", asset.workspaceId().value())
                .param("name", asset.name())
                .param("type", asset.type().name())
                .param("description", asset.description())
                .param("owner", asset.owner() == null ? null : asset.owner().value())
                .param("now", Timestamp.from(asset.createdAt()))
                .param("createdBy", createdBy == null ? null : createdBy.value())
                .update() == 1;
    }

    @Override
    public Optional<AssetView> findAsset(WorkspaceId workspaceId, AssetId assetId) {
        return jdbc.sql("SELECT " + ASSET_COLUMNS + " FROM catalog_assets a WHERE a.workspace_id = :workspace AND a.asset_id = :id")
                .param("workspace", workspaceId.value())
                .param("id", assetId.value())
                .query(JdbcCatalogRepository::asset)
                .optional();
    }

    @Override
    public Optional<AssetView> findLiveAssetByName(WorkspaceId workspaceId, String name) {
        return jdbc.sql("SELECT " + ASSET_COLUMNS + " FROM catalog_assets a WHERE a.workspace_id = :workspace"
                        + " AND a.state = 'ACTIVE' AND lower(a.name) = lower(:name)")
                .param("workspace", workspaceId.value())
                .param("name", name)
                .query(JdbcCatalogRepository::asset)
                .optional();
    }

    @Override
    public Optional<AssetView> lockAsset(WorkspaceId workspaceId, AssetId assetId) {
        Optional<UUID> locked = jdbc.sql("SELECT asset_id FROM catalog_assets WHERE workspace_id = :workspace"
                        + " AND asset_id = :id FOR UPDATE")
                .param("workspace", workspaceId.value())
                .param("id", assetId.value())
                .query(UUID.class)
                .optional();
        return locked.isEmpty() ? Optional.empty() : findAsset(workspaceId, assetId);
    }

    @Override
    public boolean updateAsset(WorkspaceId workspaceId, AssetId assetId, Instant expected, String name,
            String description, AccountId owner, Instant now) {
        return jdbc.sql("""
                UPDATE catalog_assets SET name = :name, description = :description, owner_account_id = :owner,
                       updated_at = :now
                WHERE workspace_id = :workspace AND asset_id = :id AND state = 'ACTIVE' AND updated_at = :expected
                """)
                .param("workspace", workspaceId.value())
                .param("id", assetId.value())
                .param("name", name)
                .param("description", description)
                .param("owner", owner == null ? null : owner.value())
                .param("now", Timestamp.from(now))
                .param("expected", Timestamp.from(expected))
                .update() == 1;
    }

    @Override
    public void replaceTags(WorkspaceId workspaceId, AssetId assetId, List<String> tags, Instant now) {
        jdbc.sql("DELETE FROM catalog_asset_tags WHERE asset_id = :asset AND workspace_id = :workspace")
                .param("asset", assetId.value())
                .param("workspace", workspaceId.value())
                .update();
        for (String tag : tags) {
            jdbc.sql("""
                    INSERT INTO catalog_tags (tag_id, workspace_id, name, created_at)
                    VALUES (:id, :workspace, :name, :now)
                    ON CONFLICT (workspace_id, name) DO NOTHING
                    """)
                    .param("id", UUID.randomUUID())
                    .param("workspace", workspaceId.value())
                    .param("name", tag)
                    .param("now", Timestamp.from(now))
                    .update();
            jdbc.sql("""
                    INSERT INTO catalog_asset_tags (asset_id, tag_id, workspace_id)
                    SELECT :asset, t.tag_id, t.workspace_id FROM catalog_tags t
                    WHERE t.workspace_id = :workspace AND t.name = :name
                    """)
                    .param("asset", assetId.value())
                    .param("workspace", workspaceId.value())
                    .param("name", tag)
                    .update();
        }
    }

    @Override
    public void touchAsset(WorkspaceId workspaceId, AssetId assetId, Instant now) {
        jdbc.sql("UPDATE catalog_assets SET updated_at = GREATEST(:now, updated_at + interval '1 microsecond')"
                        + " WHERE workspace_id = :workspace AND asset_id = :id")
                .param("workspace", workspaceId.value())
                .param("id", assetId.value())
                .param("now", Timestamp.from(now))
                .update();
    }

    @Override
    public boolean markAssetDeleted(WorkspaceId workspaceId, AssetId assetId, AccountId by, Instant now) {
        return jdbc.sql("""
                UPDATE catalog_assets SET state = 'DELETED', deleted_at = :now, deleted_by = :by,
                       updated_at = GREATEST(:now, updated_at + interval '1 microsecond')
                WHERE workspace_id = :workspace AND asset_id = :id AND state = 'ACTIVE'
                """)
                .param("workspace", workspaceId.value())
                .param("id", assetId.value())
                .param("by", by == null ? null : by.value())
                .param("now", Timestamp.from(now))
                .update() == 1;
    }

    // --- Versions ------------------------------------------------------------------------------

    @Override
    public int nextVersionNumber(AssetId assetId) {
        return jdbc.sql("SELECT COALESCE(max(version_number), 0) + 1 FROM catalog_asset_versions WHERE asset_id = :id")
                .param("id", assetId.value())
                .query(Integer.class)
                .single();
    }

    @Override
    public void insertVersion(WorkspaceId workspaceId, AssetId assetId, int versionNumber,
            VersionRegistration registration, AccountId createdBy, Instant now) {
        jdbc.sql("""
                INSERT INTO catalog_asset_versions (version_id, asset_id, workspace_id, version_number, format_id,
                        format_options, schema_id, storage_provider, storage_object_key, size_bytes, sha256,
                        storage_tier, policy_id, policy_revision, source_job_id, state, created_at, created_by)
                VALUES (:id, :asset, :workspace, :number, :format, CAST(:options AS jsonb), :schema, :provider, :key,
                        :size, :sha, :tier, :policy, :revision, :job, 'AVAILABLE', :now, :createdBy)
                """)
                .param("id", registration.versionId().value())
                .param("asset", assetId.value())
                .param("workspace", workspaceId.value())
                .param("number", versionNumber)
                .param("format", registration.formatId())
                .param("options", registration.formatOptions().isEmpty() ? null
                        : JSON.writeValueAsString(new TreeMap<>(registration.formatOptions())))
                .param("schema", registration.schemaId())
                .param("provider", registration.reference().provider())
                .param("key", registration.reference().objectKey())
                .param("size", registration.sizeBytes())
                .param("sha", registration.sha256())
                .param("tier", registration.tier().name())
                .param("policy", registration.policyId())
                .param("revision", registration.policyRevision())
                .param("job", registration.sourceJobId() == null ? null : registration.sourceJobId().value())
                .param("now", Timestamp.from(now))
                .param("createdBy", createdBy == null ? null : createdBy.value())
                .update();
    }

    @Override
    public Optional<VersionView> findVersion(WorkspaceId workspaceId, AssetId assetId, int versionNumber) {
        return jdbc.sql("SELECT " + VERSION_COLUMNS + " FROM catalog_asset_versions v"
                        + " WHERE v.workspace_id = :workspace AND v.asset_id = :asset AND v.version_number = :number")
                .param("workspace", workspaceId.value())
                .param("asset", assetId.value())
                .param("number", versionNumber)
                .query(JdbcCatalogRepository::version)
                .optional();
    }

    @Override
    public Optional<VersionView> findVersion(WorkspaceId workspaceId, AssetVersionId versionId) {
        return jdbc.sql("SELECT " + VERSION_COLUMNS + " FROM catalog_asset_versions v"
                        + " WHERE v.workspace_id = :workspace AND v.version_id = :id")
                .param("workspace", workspaceId.value())
                .param("id", versionId.value())
                .query(JdbcCatalogRepository::version)
                .optional();
    }

    @Override
    public Optional<VersionView> findVersionForSystem(AssetVersionId versionId) {
        return jdbc.sql("SELECT " + VERSION_COLUMNS + " FROM catalog_asset_versions v WHERE v.version_id = :id")
                .param("id", versionId.value())
                .query(JdbcCatalogRepository::version)
                .optional();
    }

    @Override
    public List<VersionSummary> summarize(WorkspaceId workspaceId, Collection<AssetVersionId> versionIds) {
        UUID[] ids = versionIds.stream().map(AssetVersionId::value).distinct().toArray(UUID[]::new);
        return jdbc.sql("""
                        SELECT v.version_id, v.asset_id, a.name, v.version_number, v.format_id, v.state, v.source_job_id,
                               v.created_at
                        FROM catalog_asset_versions v JOIN catalog_assets a ON a.asset_id = v.asset_id
                        WHERE v.workspace_id = :workspace AND v.version_id = ANY(:ids)
                        ORDER BY a.name, v.version_number
                        """)
                .param("workspace", workspaceId.value())
                .param("ids", ids)
                .query((rs, n) -> {
                    UUID job = rs.getObject("source_job_id", UUID.class);
                    return new VersionSummary(new AssetVersionId(rs.getObject("version_id", UUID.class)),
                            new AssetId(rs.getObject("asset_id", UUID.class)), rs.getString("name"),
                            rs.getInt("version_number"), rs.getString("format_id"),
                            VersionState.valueOf(rs.getString("state")), job == null ? null : new JobId(job),
                            rs.getTimestamp("created_at").toInstant());
                })
                .list();
    }

    @Override
    public Optional<VersionView> latestAvailable(WorkspaceId workspaceId, AssetId assetId) {
        return jdbc.sql("SELECT " + VERSION_COLUMNS + " FROM catalog_asset_versions v WHERE v.workspace_id = :workspace"
                        + " AND v.asset_id = :asset AND v.state = 'AVAILABLE' ORDER BY v.version_number DESC LIMIT 1")
                .param("workspace", workspaceId.value())
                .param("asset", assetId.value())
                .query(JdbcCatalogRepository::version)
                .optional();
    }

    @Override
    public List<VersionView> availableVersions(WorkspaceId workspaceId, AssetId assetId) {
        return jdbc.sql("SELECT " + VERSION_COLUMNS + " FROM catalog_asset_versions v WHERE v.workspace_id = :workspace"
                        + " AND v.asset_id = :asset AND v.state = 'AVAILABLE' ORDER BY v.version_number")
                .param("workspace", workspaceId.value())
                .param("asset", assetId.value())
                .query(JdbcCatalogRepository::version)
                .list();
    }

    @Override
    public Page<VersionView> versions(WorkspaceId workspaceId, AssetId assetId, List<VersionState> states,
            PageRequest page) {
        String[] names = states.stream().map(Enum::name).toArray(String[]::new);
        long total = jdbc.sql("SELECT count(*) FROM catalog_asset_versions v WHERE v.workspace_id = :workspace"
                        + " AND v.asset_id = :asset AND v.state = ANY(:states)")
                .param("workspace", workspaceId.value())
                .param("asset", assetId.value())
                .param("states", names)
                .query(Long.class)
                .single();
        List<VersionView> items = jdbc.sql("SELECT " + VERSION_COLUMNS + " FROM catalog_asset_versions v"
                        + " WHERE v.workspace_id = :workspace AND v.asset_id = :asset AND v.state = ANY(:states)"
                        + " ORDER BY v.version_number DESC LIMIT :limit OFFSET :offset")
                .param("workspace", workspaceId.value())
                .param("asset", assetId.value())
                .param("states", names)
                .param("limit", page.size())
                .param("offset", page.offset())
                .query(JdbcCatalogRepository::version)
                .list();
        return Page.of(items, page, total);
    }

    @Override
    public boolean markVersionDeleted(AssetVersionId versionId, AccountId by, Instant now, Instant purgeAfter) {
        return jdbc.sql("""
                UPDATE catalog_asset_versions SET state = 'DELETED', deleted_at = :now, deleted_by = :by,
                       purge_after = :purgeAfter
                WHERE version_id = :id AND state = 'AVAILABLE'
                """)
                .param("id", versionId.value())
                .param("by", by == null ? null : by.value())
                .param("now", Timestamp.from(now))
                .param("purgeAfter", Timestamp.from(purgeAfter))
                .update() == 1;
    }

    @Override
    public boolean markVersionPurged(AssetVersionId versionId, Instant now) {
        return jdbc.sql("""
                UPDATE catalog_asset_versions SET state = 'PURGED', purged_at = :now
                WHERE version_id = :id AND state = 'DELETED' AND purge_after <= :now
                """)
                .param("id", versionId.value())
                .param("now", Timestamp.from(now))
                .update() == 1;
    }

    @Override
    public List<VersionView> versionsWithoutSchema(WorkspaceId workspaceId, AssetVersionId after, int limit) {
        return jdbc.sql("SELECT " + VERSION_COLUMNS + " FROM catalog_asset_versions v"
                        + " WHERE v.workspace_id = :workspace AND v.state = 'AVAILABLE' AND v.schema_id IS NULL"
                        + " AND (CAST(:after AS uuid) IS NULL OR v.version_id > CAST(:after AS uuid))"
                        + " ORDER BY v.version_id LIMIT :limit")
                .param("workspace", workspaceId.value())
                .param("after", after == null ? null : after.value())
                .param("limit", limit)
                .query(JdbcCatalogRepository::version)
                .list();
    }

    @Override
    public boolean recordMissingSchema(AssetVersionId versionId, UUID schemaId) {
        return jdbc.sql("UPDATE catalog_asset_versions SET schema_id = :schema"
                        + " WHERE version_id = :id AND schema_id IS NULL AND state = 'AVAILABLE'")
                .param("schema", Objects.requireNonNull(schemaId, "schemaId"))
                .param("id", versionId.value())
                .update() == 1;
    }

    // --- Search --------------------------------------------------------------------------------

    @Override
    public Page<AssetView> search(WorkspaceId workspaceId, AssetFilter filter, PageRequest page) {
        StringBuilder where = new StringBuilder(" WHERE a.workspace_id = :workspace AND a.state = :state");
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("workspace", workspaceId.value());
        params.put("state", filter.state().name());
        if (filter.text() != null) {
            where.append(" AND (a.name ILIKE :text ESCAPE '\\' OR a.description ILIKE :text ESCAPE '\\')");
            params.put("text", CatalogRules.likeContains(filter.text()));
        }
        if (filter.tag() != null) {
            where.append(" AND EXISTS (SELECT 1 FROM catalog_asset_tags at JOIN catalog_tags t ON t.tag_id = at.tag_id"
                    + " WHERE at.asset_id = a.asset_id AND t.workspace_id = :workspace AND t.name = :tag)");
            params.put("tag", filter.tag());
        }
        if (filter.type() != null) {
            where.append(" AND a.asset_type = :type");
            params.put("type", filter.type().name());
        }
        if (filter.owner() != null) {
            where.append(" AND a.owner_account_id = :owner");
            params.put("owner", filter.owner().value());
        }
        if (filter.createdFrom() != null) {
            where.append(" AND a.created_at >= :createdFrom");
            params.put("createdFrom", Timestamp.from(filter.createdFrom()));
        }
        if (filter.createdTo() != null) {
            where.append(" AND a.created_at < :createdTo");
            params.put("createdTo", Timestamp.from(filter.createdTo()));
        }
        String order = switch (filter.sort()) {
            case NAME_ASC -> "lower(a.name) ASC, a.asset_id ASC";
            case NAME_DESC -> "lower(a.name) DESC, a.asset_id DESC";
            case CREATED_ASC -> "a.created_at ASC, a.asset_id ASC";
            case CREATED_DESC -> "a.created_at DESC, a.asset_id DESC";
            case UPDATED_ASC -> "a.updated_at ASC, a.asset_id ASC";
            case UPDATED_DESC -> "a.updated_at DESC, a.asset_id DESC";
        };
        long total = jdbc.sql("SELECT count(*) FROM catalog_assets a" + where).params(params).query(Long.class).single();
        Map<String, Object> pageParams = new LinkedHashMap<>(params);
        pageParams.put("limit", page.size());
        pageParams.put("offset", page.offset());
        // The page's rows are chosen first, so tags and version counts are computed for those rows
        // only, not for every row an OFFSET skips.
        List<AssetView> items = jdbc.sql("SELECT " + ASSET_COLUMNS + " FROM (SELECT a.* FROM catalog_assets a" + where
                        + " ORDER BY " + order + " LIMIT :limit OFFSET :offset) a ORDER BY " + order)
                .params(pageParams)
                .query(JdbcCatalogRepository::asset)
                .list();
        return Page.of(items, page, total);
    }

    @Override
    public List<String> tags(WorkspaceId workspaceId) {
        return jdbc.sql("""
                SELECT t.name FROM catalog_tags t
                WHERE t.workspace_id = :workspace
                  AND EXISTS (SELECT 1 FROM catalog_asset_tags at JOIN catalog_assets a ON a.asset_id = at.asset_id
                              WHERE at.tag_id = t.tag_id AND a.state = 'ACTIVE')
                ORDER BY t.name
                """)
                .param("workspace", workspaceId.value())
                .query(String.class)
                .list();
    }

    // --- Mapping -------------------------------------------------------------------------------

    private static AssetView asset(ResultSet rs, int row) throws SQLException {
        Array tags = rs.getArray("tags");
        List<String> tagNames = tags == null ? List.of() : new ArrayList<>(Arrays.asList((String[]) tags.getArray()));
        int latest = rs.getInt("latest_version");
        Integer latestVersion = rs.wasNull() ? null : latest;
        UUID owner = rs.getObject("owner_account_id", UUID.class);
        Timestamp deletedAt = rs.getTimestamp("deleted_at");
        return new AssetView(
                new AssetId(rs.getObject("asset_id", UUID.class)),
                new WorkspaceId(rs.getObject("workspace_id", UUID.class)),
                rs.getString("name"),
                AssetType.valueOf(rs.getString("asset_type")),
                rs.getString("description"),
                owner == null ? null : new AccountId(owner),
                tagNames,
                AssetState.valueOf(rs.getString("state")),
                latestVersion,
                rs.getInt("available_versions"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant(),
                deletedAt == null ? null : deletedAt.toInstant());
    }

    private static VersionView version(ResultSet rs, int row) throws SQLException {
        String options = rs.getString("options");
        UUID job = rs.getObject("source_job_id", UUID.class);
        UUID createdBy = rs.getObject("created_by", UUID.class);
        UUID deletedBy = rs.getObject("deleted_by", UUID.class);
        return new VersionView(
                new AssetVersionId(rs.getObject("version_id", UUID.class)),
                new AssetId(rs.getObject("asset_id", UUID.class)),
                new WorkspaceId(rs.getObject("workspace_id", UUID.class)),
                rs.getInt("version_number"),
                rs.getString("format_id"),
                options == null ? Map.of() : JSON.readValue(options, OPTIONS),
                rs.getObject("schema_id", UUID.class),
                new StorageReference(rs.getString("storage_provider"), rs.getString("storage_object_key")),
                rs.getLong("size_bytes"),
                rs.getString("sha256"),
                StorageTier.valueOf(rs.getString("storage_tier")),
                rs.getObject("policy_id", UUID.class),
                rs.getInt("policy_revision"),
                job == null ? null : new JobId(job),
                VersionState.valueOf(rs.getString("state")),
                rs.getTimestamp("created_at").toInstant(),
                createdBy == null ? null : new AccountId(createdBy),
                instant(rs, "deleted_at"),
                deletedBy == null ? null : new AccountId(deletedBy),
                instant(rs, "purge_after"),
                instant(rs, "purged_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
