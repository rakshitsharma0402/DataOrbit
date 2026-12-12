package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetVersionCommands;
import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogSettings;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionRegistration;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionView;
import io.github.rakshitsharma0402.dataorbit.catalog.application.CatalogService;
import io.github.rakshitsharma0402.dataorbit.catalog.infrastructure.JdbcCatalogRepository;
import io.github.rakshitsharma0402.dataorbit.configuration.PolicyRevision;
import io.github.rakshitsharma0402.dataorbit.execution.api.MaintenanceTask;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskCommands;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskRunReport;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskState;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskType;
import io.github.rakshitsharma0402.dataorbit.execution.application.DefaultMaintenanceTasks;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessControl;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.CorrelationId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import io.github.rakshitsharma0402.dataorbit.storage.api.AssetVersionObject;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectWriteRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectWriteResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageTier;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The catalog through {@code /api/v2} on the real application (#102): registration, metadata search
 * with filters and workspace isolation, optimistic updates, deletion with a retention window and
 * {@code DeletionGuard}s, download, and the verified purge.
 */
class CatalogApiTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static V2Api api;
    private static V2Api.Client admin;
    private static String workspace;

    @BeforeAll
    static void start() throws Exception {
        api = V2Api.start();
        admin = api.admin();
        workspace = api.defaultWorkspace();
    }

    @AfterAll
    static void stop() throws Exception {
        api.close();
    }

    @Test
    void theFourFormatProvidersAreRegistered() {
        io.github.rakshitsharma0402.dataorbit.formats.api.DataFormats formats =
                api.app.getBean(io.github.rakshitsharma0402.dataorbit.formats.api.DataFormats.class);
        assertThat(formats.all()).extracting(p -> p.formatId()).containsExactly("csv", "json", "jsonl", "parquet");
        assertThat(formats.forFileName("export.NDJSON")).map(p -> p.formatId()).contains("jsonl");
    }

    @Test
    void registersFindsAndUpdatesAnAssetWithItsTags() throws Exception {
        HttpResponse<String> created = createAsset("Orders 2026", "Daily orders", List.of("sales", "daily"));
        assertThat(created.statusCode()).isEqualTo(201);
        JsonNode asset = JSON.readTree(created.body());
        String assetId = asset.get("assetId").asString();
        assertThat(created.headers().firstValue("Location")).hasValue(assets() + "/" + assetId);
        assertThat(asset.get("tags").toString()).isEqualTo("[\"daily\",\"sales\"]");
        assertThat(asset.get("state").asString()).isEqualTo("ACTIVE");
        assertThat(asset.get("availableVersions").asInt()).isZero();

        HttpResponse<String> found = api.get(admin, assets() + "/" + assetId);
        String etag = found.headers().firstValue("ETag").orElseThrow();
        assertThat(etag).isEqualTo(asset.get("etag").asString());

        HttpResponse<String> missingIfMatch = patch(assetId, "{\"description\":null}", null);
        assertThat(missingIfMatch.statusCode()).isEqualTo(428);
        assertThat(missingIfMatch.body()).contains("PRECONDITION_REQUIRED");

        HttpResponse<String> updated = patch(assetId, "{\"description\":null,\"tags\":[\"finance\"]}", etag);
        assertThat(updated.statusCode()).isEqualTo(200);
        JsonNode after = JSON.readTree(updated.body());
        assertThat(after.get("description").isNull()).isTrue();
        assertThat(after.get("tags").toString()).isEqualTo("[\"finance\"]");
        assertThat(after.get("name").asString()).isEqualTo("Orders 2026");

        HttpResponse<String> stale = patch(assetId, "{\"name\":\"Orders renamed\"}", etag);
        assertThat(stale.statusCode()).isEqualTo(409);
        assertThat(stale.body()).contains("STALE_RESOURCE");

        assertThat(api.get(admin, "/api/v2/workspaces/" + workspace + "/asset-tags").body()).contains("finance");
        assertThat(api.jdbc().sql("SELECT count(*) FROM platform_outbox WHERE event_type LIKE 'catalog.asset.%'")
                .query(Long.class).single()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void namesAreUniqueAmongLiveAssetsAndValidated() throws Exception {
        assertThat(createAsset("Customers", null, List.of()).statusCode()).isEqualTo(201);
        HttpResponse<String> duplicate = createAsset("customers", null, List.of());
        assertThat(duplicate.statusCode()).isEqualTo(409);
        assertThat(duplicate.body()).contains("ASSET_NAME_TAKEN");

        HttpResponse<String> badTag = createAsset("Tagged", null, List.of("Not Valid"));
        assertThat(badTag.statusCode()).isEqualTo(400);
        assertThat(badTag.body()).contains("tags/0");

        HttpResponse<String> unknownField = api.post(admin, assets(), "{\"name\":\"x\",\"colour\":\"red\"}");
        assertThat(unknownField.statusCode()).isEqualTo(400);
    }

    @Test
    void searchFiltersByTextTagTypeOwnerAndDateAndNeverCrossesWorkspaces() throws Exception {
        String ownerId = api.jdbc().sql("SELECT account_id::text FROM identity_accounts WHERE username = 'admin'")
                .query(String.class).single();
        createAsset("Search alpha", "Weather readings", List.of("weather"));
        api.post(admin, assets(), V2Api.json(Map.of("name", "Search beta", "ownerAccountId", ownerId)));
        createAsset("Search 100%_literal", null, List.of());

        assertThat(names(search("q=weather"))).containsExactly("Search alpha");
        assertThat(names(search("q=SEARCH%20ALPHA"))).containsExactly("Search alpha");
        assertThat(names(search("tag=weather"))).containsExactly("Search alpha");
        assertThat(names(search("owner=" + ownerId + "&q=search"))).containsExactly("Search beta");
        assertThat(names(search("q=100%25_"))).containsExactly("Search 100%_literal");
        assertThat(names(search("q=search&sort=name,asc")))
                .containsExactly("Search 100%_literal", "Search alpha", "Search beta");
        assertThat(names(search("q=search&type=DATASET"))).hasSize(3);
        assertThat(names(search("q=search&createdFrom=" + Instant.now().plusSeconds(3600)))).isEmpty();
        JsonNode paged = JSON.readTree(search("q=search&size=2&page=1").body());
        assertThat(paged.get("page").get("totalItems").asInt()).isEqualTo(3);
        assertThat(paged.get("items").size()).isEqualTo(1);

        assertThat(search("colour=red").statusCode()).isEqualTo(400);
        assertThat(search("sort=size").statusCode()).isEqualTo(400);
        assertThat(search("state=GONE").statusCode()).isEqualTo(400);

        // Another workspace sees none of these, and a non-member cannot read this one.
        HttpResponse<String> other = api.post(admin, "/api/v2/workspaces",
                V2Api.json(Map.of("slug", "search-other", "name", "Other")));
        String otherWorkspace = V2Api.field(other.body(), "workspaceId");
        HttpResponse<String> otherSearch = api.get(admin, "/api/v2/workspaces/" + otherWorkspace + "/assets?q=search");
        assertThat(JSON.readTree(otherSearch.body()).get("items").size()).isZero();

        api.createAccount(admin, "outsider", "outsider-password-1234");
        V2Api.Client outsider = api.signIn("outsider", "outsider-password-1234");
        HttpResponse<String> denied = api.get(outsider, assets() + "?q=search");
        assertThat(denied.statusCode()).isEqualTo(404);
        assertThat(denied.body()).contains("WORKSPACE_NOT_FOUND");
    }

    @Test
    void versionsAreListedDownloadedDeletedAndPurgedWithVerifiedEvidence() throws Exception {
        String assetId = V2Api.field(createAsset("Purge me", null, List.of()).body(), "assetId");
        byte[] first = "id,name\n1,Ada\n".getBytes(StandardCharsets.UTF_8);
        byte[] second = "id,name\n1,Ada\n2,Grace\n".getBytes(StandardCharsets.UTF_8);
        VersionView v1 = registerVersion(assetId, first);
        VersionView v2 = registerVersion(assetId, second);
        assertThat(v1.versionNumber()).isEqualTo(1);
        assertThat(v2.versionNumber()).isEqualTo(2);
        assertThat(v1.reference()).isNotEqualTo(v2.reference());

        JsonNode list = JSON.readTree(api.get(admin, assets() + "/" + assetId + "/versions").body());
        assertThat(list.get("items").size()).isEqualTo(2);
        assertThat(list.get("items").get(0).get("versionNumber").asInt()).isEqualTo(2);
        assertThat(list.toString()).doesNotContain("workspaces/").doesNotContain(api.root.toString());
        JsonNode one = JSON.readTree(api.get(admin, assets() + "/" + assetId + "/versions/1").body());
        assertThat(one.get("sha256").asString()).isEqualTo(sha256(first));
        assertThat(one.get("tier").asString()).isEqualTo("HOT");
        assertThat(one.get("formatOptions").get("delimiter").asString()).isEqualTo(",");

        HttpResponse<byte[]> download = api.http.send(java.net.http.HttpRequest.newBuilder(
                        java.net.URI.create(api.base + assets() + "/" + assetId + "/versions/1/content"))
                .header("Cookie", "DATAORBIT_SESSION=" + admin.token()).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertThat(download.statusCode()).isEqualTo(200);
        assertThat(download.body()).isEqualTo(first);
        assertThat(download.headers().firstValue("Content-Disposition").orElseThrow()).contains("Purge-me-v1.csv");
        assertThat(download.headers().firstValue("X-Content-SHA256")).hasValue(sha256(first));

        HttpResponse<String> deleted = api.delete(admin, assets() + "/" + assetId + "/versions/1");
        assertThat(deleted.statusCode()).isEqualTo(202);
        Instant purgeAfter = Instant.parse(JSON.readTree(deleted.body()).get("purgeAfter").asString());
        assertThat(purgeAfter).isAfter(Instant.now().plus(CatalogSettings.DEFAULT_RETENTION).minusSeconds(60));
        assertThat(api.get(admin, assets() + "/" + assetId + "/versions/1/content").statusCode()).isEqualTo(409);
        assertThat(JSON.readTree(api.get(admin, assets() + "/" + assetId + "/versions").body()).get("items").size())
                .isEqualTo(1);
        assertThat(JSON.readTree(api.get(admin, assets() + "/" + assetId + "/versions?state=DELETED").body())
                .get("items").get(0).get("purgeAfter").asString()).isNotNull();
        assertThat(api.delete(admin, assets() + "/" + assetId + "/versions/1").statusCode()).isEqualTo(404);

        // Nothing is removed before the window ends.
        DefaultMaintenanceTasks tasks = api.app.getBean(DefaultMaintenanceTasks.class);
        tasks.runDue();
        Path bytes = api.root.resolve(v1.reference().objectKey());
        assertThat(bytes).exists();

        endWindow(v1.versionId());
        TaskRunReport report = tasks.runDue();
        assertThat(report.completed()).isEqualTo(1);
        assertThat(bytes).doesNotExist();
        assertThat(api.root.resolve(v2.reference().objectKey())).exists();
        assertThat(state(v1.versionId())).isEqualTo("PURGED");
        assertThat(api.jdbc().sql("SELECT count(*) FROM catalog_asset_versions WHERE version_id = :id")
                .param("id", v1.versionId().value()).query(Long.class).single()).isEqualTo(1);
        assertThat(api.jdbc().sql("SELECT count(*) FROM platform_outbox WHERE event_type = 'catalog.asset-version.purged'")
                .query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void aChangedObjectBlocksThePurgeAndIsKept() throws Exception {
        String assetId = V2Api.field(createAsset("Changed bytes", null, List.of()).body(), "assetId");
        VersionView version = registerVersion(assetId, "a,b\n1,2\n".getBytes(StandardCharsets.UTF_8));
        assertThat(api.delete(admin, assets() + "/" + assetId + "/versions/1").statusCode()).isEqualTo(202);
        Path bytes = api.root.resolve(version.reference().objectKey());
        Files.writeString(bytes, "a,b\n9,9\n");
        endWindow(version.versionId());

        api.app.getBean(DefaultMaintenanceTasks.class).runDue();

        assertThat(bytes).hasContent("a,b\n9,9\n");
        assertThat(state(version.versionId())).isEqualTo("DELETED");
        MaintenanceTask task = api.app.getBean(TaskCommands.class)
                .latest(version.versionId().value(), TaskType.VERSION_PURGE).orElseThrow();
        assertThat(task.state()).isEqualTo(TaskState.BLOCKED);
        assertThat(task.lastError()).contains("CHECKSUM_MISMATCH").doesNotContain(api.root.toString());
    }

    @Test
    void deletingAnAssetDeletesItsVersionsAndFreesItsName() throws Exception {
        String assetId = V2Api.field(createAsset("Short lived", null, List.of()).body(), "assetId");
        registerVersion(assetId, "x\n1\n".getBytes(StandardCharsets.UTF_8));
        registerVersion(assetId, "x\n2\n".getBytes(StandardCharsets.UTF_8));

        HttpResponse<String> deleted = api.delete(admin, assets() + "/" + assetId);
        assertThat(deleted.statusCode()).isEqualTo(202);
        assertThat(JSON.readTree(deleted.body()).get("deletedVersions").asInt()).isEqualTo(2);
        assertThat(names(search("q=short"))).isEmpty();
        assertThat(names(search("q=short&state=DELETED"))).containsExactly("Short lived");
        assertThat(createAsset("Short lived", null, List.of()).statusCode()).isEqualTo(201);
        assertThat(api.jdbc().sql("SELECT count(*) FROM execution_maintenance_tasks t JOIN catalog_asset_versions v"
                        + " ON v.version_id = t.subject_id WHERE v.asset_id = :asset AND t.state = 'PENDING'")
                .param("asset", UUID.fromString(assetId)).query(Long.class).single()).isEqualTo(2);
    }

    @Test
    void aGuardThatObjectsRefusesDeletionWithVersionInUse() throws Exception {
        String assetId = V2Api.field(createAsset("Guarded", null, List.of()).body(), "assetId");
        VersionView version = registerVersion(assetId, "g\n1\n".getBytes(StandardCharsets.UTF_8));
        CatalogService guarded = new CatalogService(new JdbcCatalogRepository(api.jdbc()),
                api.app.getBean(DomainEventPublisher.class), api.app.getBean(AccessControl.class),
                api.app.getBean(TaskCommands.class), api.app.getBean(StorageService.class),
                List.of((context, versionId) -> Optional.of("a pipeline reads it")),
                new CatalogSettings(CatalogSettings.DEFAULT_RETENTION),
                new TransactionTemplate(api.app.getBean(PlatformTransactionManager.class)), java.time.Clock.systemUTC());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> guarded.requestDeletion(system(), new AssetId(
                        UUID.fromString(assetId)), 1))
                .hasMessageContaining("a pipeline reads it")
                .extracting(e -> ((io.github.rakshitsharma0402.dataorbit.kernel.api.DataOrbitException) e).errorCode().code())
                .isEqualTo("VERSION_IN_USE");
        assertThat(state(version.versionId())).isEqualTo("AVAILABLE");
    }

    // --- Helpers -------------------------------------------------------------------------------

    private static String assets() {
        return "/api/v2/workspaces/" + workspace + "/assets";
    }

    private static HttpResponse<String> createAsset(String name, String description, List<String> tags)
            throws Exception {
        StringBuilder json = new StringBuilder("{\"name\":").append(JSON.writeValueAsString(name));
        if (description != null) {
            json.append(",\"description\":").append(JSON.writeValueAsString(description));
        }
        json.append(",\"tags\":").append(JSON.writeValueAsString(tags)).append('}');
        return api.post(admin, assets(), json.toString());
    }

    private static HttpResponse<String> patch(String assetId, String body, String etag) throws Exception {
        return api.send("PATCH", assets() + "/" + assetId, body, admin, true,
                etag == null ? Map.of() : Map.of("If-Match", etag));
    }

    private static HttpResponse<String> search(String query) throws Exception {
        return api.get(admin, assets() + "?" + query);
    }

    private static List<String> names(HttpResponse<String> response) throws Exception {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode items = JSON.readTree(response.body()).get("items");
        return java.util.stream.StreamSupport.stream(items.spliterator(), false)
                .map(item -> item.get("name").asString()).toList();
    }

    private static WorkspaceContext system() {
        return WorkspaceContext.system(WorkspaceId.parse(workspace), CorrelationId.random());
    }

    /** Writes bytes through storage and registers them as the asset's next version. */
    static VersionView registerVersion(String assetId, byte[] content) throws Exception {
        AssetId asset = new AssetId(UUID.fromString(assetId));
        AssetVersionId versionId = AssetVersionId.random();
        ObjectWriteResult written = api.app.getBean(StorageService.class).write(
                new ObjectWriteRequest(new AssetVersionObject(WorkspaceId.parse(workspace).value(), asset.value(),
                        versionId.value()), 1_000_000), new ByteArrayInputStream(content));
        PolicyRevision policy = api.app.getBean(PolicyRevision.class);
        return api.app.getBean(AssetVersionCommands.class).register(system(), asset, new VersionRegistration(versionId,
                written.reference(), written.sizeBytes(), written.sha256(), StorageTier.HOT, policy.policyId(),
                policy.revision(), "csv", Map.of("delimiter", ","), null, null));
    }

    /** Moves a deleted version's window and its purge task into the past, as if 7 days had passed. */
    private static void endWindow(AssetVersionId versionId) {
        api.jdbc().sql("""
                UPDATE catalog_asset_versions SET deleted_at = deleted_at - interval '8 days',
                       purge_after = purge_after - interval '8 days'
                WHERE version_id = :id
                """).param("id", versionId.value()).update();
        api.jdbc().sql("UPDATE execution_maintenance_tasks SET due_at = due_at - interval '8 days' WHERE subject_id = :id")
                .param("id", versionId.value()).update();
    }

    private static String state(AssetVersionId versionId) {
        return api.jdbc().sql("SELECT state FROM catalog_asset_versions WHERE version_id = :id")
                .param("id", versionId.value()).query(String.class).single();
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
