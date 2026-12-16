package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import io.github.rakshitsharma0402.dataorbit.execution.api.TaskRunReport;
import io.github.rakshitsharma0402.dataorbit.execution.application.DefaultMaintenanceTasks;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Milestone 2 acceptance (#106): data assets in the four formats are registered, stored, versioned,
 * found by metadata search and deleted through purge on the real application; and the catalog
 * search budget of specification 08 is measured over 10,000 assets and 100,000 versions.
 */
class M2AcceptanceTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Path SEARCH_REPORT = Path.of("target", "catalog-search-report.txt");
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
    void assetsInEveryFormatAreVersionedFoundAndDeletedThroughPurge() throws Exception {
        String orders = createAsset("M2 orders", "Pipe-separated export with a comment header", List.of("m2", "sales"));
        String events = createAsset("M2 events", "Click events as JSON Lines", List.of("m2", "web"));
        String customers = createAsset("M2 customers", "Customer list as a JSON array", List.of("m2"));
        String metrics = createAsset("M2 metrics", "Daily metrics in Parquet", List.of("m2", "daily"));

        assertThat(upload(orders, "format=csv&delimiter=%7C&comments=hash",
                bytes("# exported by the shop\nid|total\n1|9.5\n2|3\n")).statusCode()).isEqualTo(201);
        assertThat(upload(orders, "format=csv&delimiter=%7C&comments=hash",
                bytes("# exported by the shop\nid|total|currency\n3|4|EUR\n")).statusCode()).isEqualTo(201);
        assertThat(upload(events, "format=jsonl", bytes("{\"at\":\"2026-12-12\",\"page\":\"/\"}\n{\"at\":\"2026-12-13\",\"page\":\"/a\"}\n"))
                .statusCode()).isEqualTo(201);
        assertThat(upload(customers, "format=json", bytes("[{\"id\":1,\"name\":\"Ada\"},{\"id\":2,\"name\":\"Grace\"}]"))
                .statusCode()).isEqualTo(201);
        assertThat(upload(metrics, "format=parquet", parquet()).statusCode()).isEqualTo(201);

        assertThat(names("q=M2")).containsExactlyInAnyOrder("M2 orders", "M2 events", "M2 customers", "M2 metrics");
        assertThat(names("q=json")).containsExactlyInAnyOrder("M2 events", "M2 customers");
        assertThat(names("tag=daily")).containsExactly("M2 metrics");
        assertThat(names("q=m2&type=DATASET&sort=name,asc"))
                .containsExactly("M2 customers", "M2 events", "M2 metrics", "M2 orders");
        JsonNode change = JSON.readTree(api.get(admin, assets() + "/" + orders + "/versions/2/schema").body()).get("change");
        assertThat(change.get("added").get(0).get("name").asString()).isEqualTo("currency");
        assertThat(JSON.readTree(api.get(admin, assets() + "/" + metrics + "/versions/1/schema").body())
                .get("formatId").asString()).isEqualTo("parquet");

        // Delete the first orders version: its bytes stay through the window, then the purge removes them.
        String key = api.jdbc().sql("""
                SELECT storage_object_key FROM catalog_asset_versions WHERE asset_id = ?::uuid AND version_number = 1
                """).param(orders).query(String.class).single();
        Path bytes = api.root.resolve(key);
        assertThat(api.delete(admin, assets() + "/" + orders + "/versions/1").statusCode()).isEqualTo(202);
        DefaultMaintenanceTasks tasks = api.app.getBean(DefaultMaintenanceTasks.class);
        tasks.runDue();
        assertThat(bytes).exists();

        api.jdbc().sql("""
                UPDATE catalog_asset_versions SET deleted_at = deleted_at - interval '8 days',
                       purge_after = purge_after - interval '8 days'
                WHERE asset_id = ?::uuid AND version_number = 1
                """).param(orders).update();
        api.jdbc().sql("""
                UPDATE execution_maintenance_tasks SET due_at = due_at - interval '8 days'
                WHERE subject_id = (SELECT version_id FROM catalog_asset_versions WHERE asset_id = ?::uuid AND version_number = 1)
                """).param(orders).update();
        TaskRunReport report = tasks.runDue();
        assertThat(report.completed()).isEqualTo(1);
        assertThat(bytes).doesNotExist();

        JsonNode purged = JSON.readTree(api.get(admin, assets() + "/" + orders + "/versions/1").body());
        assertThat(purged.get("state").asString()).isEqualTo("PURGED");
        assertThat(purged.get("purgedAt").isNull()).isFalse();
        assertThat(api.get(admin, assets() + "/" + orders + "/versions/2/content").body()).contains("currency");
        JsonNode asset = JSON.readTree(api.get(admin, assets() + "/" + orders).body());
        assertThat(asset.get("availableVersions").asInt()).isEqualTo(1);
    }

    /**
     * Specification 08: catalog metadata search, p95 ≤ 100 ms for a page of 50 over 10,000 assets
     * and 100,000 versions in one workspace. The rows are generated in SQL, then each query shape is
     * sent over HTTP by one warm client; the timings are written to {@code target/catalog-search-report.txt}.
     */
    @Test
    void catalogSearchMeetsItsBudgetOver10000AssetsAnd100000Versions() throws Exception {
        String owner = api.jdbc().sql("SELECT account_id::text FROM identity_accounts WHERE username = 'admin'")
                .query(String.class).single();
        generateCatalog(owner);
        assertThat(api.jdbc().sql("SELECT count(*) FROM catalog_assets WHERE asset_id::text LIKE 'a0000000-%'")
                .query(Long.class).single()).isEqualTo(10_000);

        List<String> shapes = List.of("size=50", "q=asset%200042&size=50", "q=readings&size=50", "tag=tag-07&size=50",
                "owner=" + owner + "&type=DATASET&size=50", "sort=name,asc&page=40&size=50", "tag=tag-03&q=station&size=50");
        for (String shape : shapes) {
            for (int i = 0; i < 20; i++) {
                assertThat(api.get(admin, assets() + "?" + shape).statusCode()).isEqualTo(200);
            }
        }
        List<Double> all = new ArrayList<>();
        StringBuilder text = new StringBuilder("Catalog search over 10,000 assets and 100,000 versions, page of 50, "
                + "one warm client, 100 requests per shape (milliseconds)\n");
        for (String shape : shapes) {
            List<Double> times = new ArrayList<>();
            for (int i = 0; i < 100; i++) {
                long started = System.nanoTime();
                HttpResponse<String> response = api.get(admin, assets() + "?" + shape);
                times.add((System.nanoTime() - started) / 1_000_000.0);
                assertThat(response.statusCode()).isEqualTo(200);
            }
            all.addAll(times);
            text.append(String.format(Locale.ROOT, "%-60s p50 %6.1f  p95 %6.1f  p99 %6.1f  max %6.1f%n",
                    shape.replace(owner, "<owner>"), percentile(times, 50), percentile(times, 95), percentile(times, 99),
                    percentile(times, 100)));
        }
        double p95 = percentile(all, 95);
        text.append(String.format(Locale.ROOT, "%-60s p50 %6.1f  p95 %6.1f  p99 %6.1f  max %6.1f%n", "all shapes",
                percentile(all, 50), p95, percentile(all, 99), percentile(all, 100)));
        Files.createDirectories(SEARCH_REPORT.getParent());
        Files.writeString(SEARCH_REPORT, text);
        System.out.print(text);
        assertThat(p95).as("catalog search p95 in ms").isLessThanOrEqualTo(100.0);
    }

    private static void generateCatalog(String owner) {
        String policy = api.jdbc().sql("SELECT policy_id::text FROM storage_classification_policies ORDER BY revision DESC LIMIT 1")
                .query(String.class).single();
        api.jdbc().sql("""
                INSERT INTO catalog_tags (tag_id, workspace_id, name, created_at)
                SELECT ('b0000000-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid, ?::uuid,
                       'tag-' || lpad(n::text, 2, '0'), now()
                FROM generate_series(0, 19) n
                """).param(workspace).update();
        api.jdbc().sql("""
                INSERT INTO catalog_assets (asset_id, workspace_id, name, asset_type, description, owner_account_id, state,
                                            created_at, created_by, updated_at)
                SELECT ('a0000000-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid, ?::uuid,
                       'Asset ' || lpad(n::text, 5, '0'), 'DATASET',
                       CASE WHEN n % 3 = 0 THEN 'Station readings ' || n ELSE 'Generated dataset ' || n END,
                       CASE WHEN n % 2 = 0 THEN ?::uuid END, 'ACTIVE',
                       now() - (n || ' minutes')::interval, NULL, now() - (n || ' seconds')::interval
                FROM generate_series(0, 9999) n
                """).param(workspace).param(owner).update();
        api.jdbc().sql("""
                INSERT INTO catalog_asset_tags (asset_id, tag_id, workspace_id)
                SELECT ('a0000000-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid,
                       ('b0000000-0000-4000-8000-' || lpad(((n + k * 7) % 20)::text, 12, '0'))::uuid, ?::uuid
                FROM generate_series(0, 9999) n, generate_series(0, 1) k
                """).param(workspace).update();
        api.jdbc().sql("""
                INSERT INTO catalog_asset_versions (version_id, asset_id, workspace_id, version_number, format_id,
                        format_options, storage_provider, storage_object_key, size_bytes, sha256, storage_tier,
                        policy_id, policy_revision, state, created_at)
                SELECT gen_random_uuid(), ('a0000000-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid, ?::uuid, v,
                       'csv', '{"delimiter":","}'::jsonb, 'local',
                       'workspaces/generated/' || n || '/' || v, 1000, repeat('0', 64), 'HOT', ?::uuid, 1, 'AVAILABLE',
                       now()
                FROM generate_series(0, 9999) n, generate_series(1, 10) v
                """).param(workspace).param(policy).update();
        api.jdbc().sql("ANALYZE").update();
    }

    private static double percentile(List<Double> values, int percentile) {
        List<Double> sorted = values.stream().sorted().toList();
        int index = (int) Math.ceil(percentile / 100.0 * sorted.size()) - 1;
        return sorted.get(Math.max(0, Math.min(sorted.size() - 1, index)));
    }

    private static List<String> names(String query) throws Exception {
        HttpResponse<String> response = api.get(admin, assets() + "?" + query);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        List<String> names = new ArrayList<>();
        JSON.readTree(response.body()).get("items").forEach(item -> names.add(item.get("name").asString()));
        return names;
    }

    private static HttpResponse<String> upload(String assetId, String query, byte[] body) throws Exception {
        return api.upload(admin, assets() + "/" + assetId + "/versions?" + query, body, Map.of());
    }

    private static String createAsset(String name, String description, List<String> tags) throws Exception {
        HttpResponse<String> created = api.post(admin, assets(), "{\"name\":" + JSON.writeValueAsString(name)
                + ",\"description\":" + JSON.writeValueAsString(description)
                + ",\"tags\":" + JSON.writeValueAsString(tags) + "}");
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        return V2Api.field(created.body(), "assetId");
    }

    private static String assets() {
        return "/api/v2/workspaces/" + workspace + "/assets";
    }

    private static byte[] parquet() throws Exception {
        Path directory = Files.createTempDirectory("dataorbit-parquet");
        Path file = directory.resolve("m.parquet");
        try (Connection connection = DriverManager.getConnection("jdbc:duckdb:");
                Statement statement = connection.createStatement()) {
            statement.execute("COPY (SELECT DATE '2026-12-01' + i::INTEGER AS day, i * 1.5 AS value FROM range(30) t(i)) TO '"
                    + file + "' (FORMAT parquet)");
        }
        try {
            return Files.readAllBytes(file);
        } finally {
            Files.deleteIfExists(file);
            Files.deleteIfExists(directory);
        }
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
