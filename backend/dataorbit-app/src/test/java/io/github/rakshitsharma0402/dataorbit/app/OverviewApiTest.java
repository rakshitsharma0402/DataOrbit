package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.app.V2Api.Client;
import io.github.rakshitsharma0402.dataorbit.execution.application.DefaultMaintenanceTasks;
import io.github.rakshitsharma0402.dataorbit.execution.application.JobEngine;
import io.github.rakshitsharma0402.dataorbit.kernel.api.EventId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PublishedEvent;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import io.github.rakshitsharma0402.dataorbit.kernel.infrastructure.OutboxRelay;
import io.github.rakshitsharma0402.dataorbit.observability.application.OverviewProjection;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The overview projection (#122): counters follow the owners' events, agree with the owners' tables,
 * are counted once per event, are rebuilt to the same values after a reset and at restart, and the
 * overview reads stay within the read budgets of specification 08 over a year of counters.
 */
class OverviewApiTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Path REPORT = Path.of("target", "overview-budget-report.txt");
    private static final byte[] ORDERS = "order_id,region,amount\n1,north,12.5\n2,south,40\n"
            .getBytes(StandardCharsets.UTF_8);
    private static final byte[] PRICES = "sku,price\na,1\nb,2\nc,3\n".getBytes(StandardCharsets.UTF_8);
    private static final byte[] INVALID = "a,b\n1,2,3\n".getBytes(StandardCharsets.UTF_8);

    @Test
    void countersFollowEventsAndAreRebuiltAfterAReset() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String base = "/api/v2/workspaces/" + workspace;
            IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "orders.csv",
                    "targetAssetName", "Orders"), ORDERS);
            IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "prices.csv",
                    "targetAssetName", "Prices"), PRICES);
            String orders = assetId(api, "Orders");
            IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "orders.csv",
                    "targetAssetId", orders), INVALID);
            IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "orders.csv",
                    "targetAssetId", orders), ORDERS);
            assertThat(api.post(admin, base + "/assets/" + orders + "/versions/1/exports", null).statusCode())
                    .isEqualTo(202);
            api.app.getBean(JobEngine.class).runAvailable();
            // Delete Prices and let its version be purged.
            assertThat(api.delete(admin, base + "/assets/" + assetId(api, "Prices")).statusCode()).isEqualTo(202);
            api.jdbc().sql("UPDATE catalog_asset_versions SET deleted_at = deleted_at - interval '8 days',"
                    + " purge_after = purge_after - interval '8 days' WHERE state = 'DELETED'").update();
            api.jdbc().sql("UPDATE execution_maintenance_tasks SET due_at = due_at - interval '8 days'").update();
            api.app.getBean(DefaultMaintenanceTasks.class).runDue();
            deliver(api);

            JsonNode overview = read(api, admin, base + "/overview");
            assertThat(overview.get("days").asInt()).isEqualTo(7);
            assertThat(overview.get("assets").asLong()).isEqualTo(1)
                    .isEqualTo(count(api, "SELECT count(*) FROM catalog_assets WHERE state = 'ACTIVE'"));
            assertThat(overview.get("availableVersions").asLong()).isEqualTo(2)
                    .isEqualTo(count(api, "SELECT count(*) FROM catalog_asset_versions WHERE state = 'AVAILABLE'"));
            assertThat(overview.get("storageBytes").asLong()).isEqualTo(2L * ORDERS.length)
                    .isEqualTo(count(api, "SELECT COALESCE(sum(size_bytes), 0) FROM catalog_asset_versions"
                            + " WHERE purged_at IS NULL"));
            assertThat(overview.get("ingestion").get("completed").asLong()).isEqualTo(3);
            assertThat(overview.get("ingestion").get("quarantined").asLong()).isEqualTo(1);
            assertThat(overview.get("ingestion").get("failed").asLong()).isZero();
            assertThat(overview.get("quality").get("passed").asLong()).isEqualTo(3);
            assertThat(jobs(overview, "INGESTION").get("succeeded").asLong()).isEqualTo(4);
            assertThat(jobs(overview, "EXPORT").get("succeeded").asLong()).isEqualTo(1);
            assertThat(overview.get("health").asString()).isEqualTo("UP");
            assertThat(overview.get("asOf").isString()).isTrue();

            // Each event is counted once, however often it is delivered.
            OverviewProjection projection = api.app.getBean(OverviewProjection.class);
            PublishedEvent repeated = new PublishedEvent(EventId.random(), "catalog.asset.registered", 1,
                    WorkspaceId.parse(workspace), Map.of("occurredAt", Instant.now().toString(), "data", Map.of()));
            projection.on(repeated);
            projection.on(repeated);
            assertThat(read(api, admin, base + "/overview").get("assets").asLong()).isEqualTo(2);

            // Reset: the counters are emptied, then rebuilt from the recorded changes, at once or at restart.
            JsonNode before = withoutTime(read(api, admin, base + "/overview"));
            api.jdbc().sql("DELETE FROM observability_overview_counters").update();
            assertThat(read(api, admin, base + "/overview").get("assets").asLong()).isZero();
            projection.rebuild();
            assertThat(withoutTime(read(api, admin, base + "/overview"))).isEqualTo(before);
            api.jdbc().sql("DELETE FROM observability_overview_counters").update();
            api.restart("dataorbit.jobs.enabled=false");
            admin = api.admin();
            assertThat(withoutTime(read(api, admin, base + "/overview"))).isEqualTo(before);

            // The window: one day still holds today's counts; totals do not depend on it.
            assertThat(read(api, admin, base + "/overview?days=1").get("ingestion").get("completed").asLong()).isEqualTo(3);
            assertThat(read(api, admin, base + "/overview?days=90").get("assets").asLong()).isEqualTo(2);
            for (String bad : List.of("days=0", "days=91", "days=x", "other=1")) {
                assertThat(api.get(admin, base + "/overview?" + bad).statusCode()).as(bad).isEqualTo(400);
            }

            // Viewers read it; another workspace counts only its own events; non-members get 404.
            String viewer = api.createAccount(admin, "viewer", "viewer-password-1234");
            api.addMember(admin, workspace, viewer, "VIEWER");
            Client reader = api.signIn("viewer", "viewer-password-1234");
            assertThat(api.get(reader, base + "/overview").statusCode()).isEqualTo(200);
            String other = V2Api.field(api.post(admin, "/api/v2/workspaces",
                    V2Api.json(Map.of("slug", "overview-other", "name", "Other"))).body(), "workspaceId");
            JsonNode empty = read(api, admin, "/api/v2/workspaces/" + other + "/overview");
            assertThat(empty.get("assets").asLong()).isZero();
            assertThat(empty.get("jobs")).isEmpty();
            assertThat(api.get(reader, "/api/v2/workspaces/" + other + "/overview").statusCode()).isEqualTo(404);
        }
    }

    @Test
    void overviewReadsStayWithinTheReadBudgets() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String base = "/api/v2/workspaces/" + workspace;
            IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "seed.csv",
                    "targetAssetName", "seed"), ORDERS);
            deliver(api);
            int rows = generate(api, workspace, 365);

            Map<String, String> reads = Map.of(
                    "overview", base + "/overview?days=90",
                    "recent ingestion", base + "/ingestion-requests?size=5",
                    "recent failures", base + "/jobs?state=FAILED&size=5");
            StringBuilder lines = new StringBuilder();
            Map<String, Double> p95s = new java.util.TreeMap<>();
            for (Map.Entry<String, String> read : reads.entrySet()) {
                List<Double> sorted = measure(api, admin, read.getValue());
                double p50 = sorted.get(sorted.size() / 2);
                double p95 = sorted.get((int) Math.ceil(sorted.size() * 0.95) - 1);
                double p99 = sorted.get((int) Math.ceil(sorted.size() * 0.99) - 1);
                p95s.put(read.getKey(), p95);
                lines.append(String.format(Locale.ROOT, "%-17s GET %s: p50 %.1f ms, p95 %.1f ms, p99 %.1f ms, max %.1f ms%n",
                        read.getKey(), read.getValue().substring(base.length()), p50, p95, p99, sorted.getLast()));
            }
            JsonNode overview = read(api, admin, base + "/overview?days=90");
            String text = String.format(Locale.ROOT, """
                    DataOrbit overview read budget (OverviewApiTest, specification 08)
                    generated counters: %,d recorded changes over 365 days and 30 counters, plus another workspace
                    200 requests per read after 20 warm-up requests   [budgets: overview p95 <= 15 ms, p99 <= 50 ms (single read); lists p95 <= 30 ms]
                    %sjava: %s, %s %s, %d processors
                    """, rows, lines, Runtime.version(), System.getProperty("os.name"), System.getProperty("os.arch"),
                    Runtime.getRuntime().availableProcessors());
            System.out.println(text);
            if (Files.isDirectory(REPORT.getParent())) {
                Files.writeString(REPORT, text, StandardCharsets.UTF_8);
            }
            assertThat(overview.get("ingestion").get("completed").asLong()).isGreaterThan(90);
            assertThat(p95s.get("overview")).isLessThanOrEqualTo(15);
            assertThat(p95s.get("recent ingestion")).isLessThanOrEqualTo(30);
            assertThat(p95s.get("recent failures")).isLessThanOrEqualTo(30);
        }
    }

    /** Recorded changes for 30 counters on each of {@code days} days, in this and another workspace. */
    private static int generate(V2Api api, String workspace, int days) {
        String other = UUID.randomUUID().toString();
        int rows = api.jdbc().sql("""
                INSERT INTO observability_overview_events (event_id, counter, workspace_id, subject_id, bucket_date,
                                                           delta, occurred_at)
                SELECT gen_random_uuid(), c.name, w.id, NULL, current_date - d.day, 1 + (d.day % 3), now()
                FROM generate_series(0, :days - 1) AS d (day)
                CROSS JOIN (SELECT 'ingestion.completed' UNION ALL SELECT 'ingestion.quarantined'
                            UNION ALL SELECT 'quality.PASSED' UNION ALL SELECT 'quality.FAILED'
                            UNION ALL SELECT 'assets' UNION ALL SELECT 'versions' UNION ALL SELECT 'storage.bytes'
                            UNION ALL SELECT 'jobs.' || e || '.' || k
                            FROM unnest(ARRAY['succeeded', 'failed', 'recovery-required', 'cancelled']) AS e
                            CROSS JOIN unnest(ARRAY['INGESTION', 'PIPELINE_RUN', 'EXPORT', 'MAINTENANCE', 'OTHER',
                                                    'EXTRA']) AS k
                            LIMIT 30) AS c (name)
                CROSS JOIN (VALUES (CAST(:workspace AS uuid)), (CAST(:other AS uuid))) AS w (id)
                """).param("days", days).param("workspace", workspace).param("other", other).update();
        api.app.getBean(OverviewProjection.class).rebuild();
        return rows;
    }

    private static List<Double> measure(V2Api api, Client client, String path) throws Exception {
        List<Double> millis = new ArrayList<>();
        for (int i = 0; i < 220; i++) {
            long start = System.nanoTime();
            HttpResponse<String> response = api.get(client, path);
            long took = System.nanoTime() - start;
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
            if (i >= 20) {
                millis.add(took / 1e6);
            }
        }
        return millis.stream().sorted().toList();
    }

    private static void deliver(V2Api api) {
        api.app.getBean(OutboxRelay.class).deliverPending();
    }

    private static JsonNode read(V2Api api, Client client, String path) throws Exception {
        HttpResponse<String> response = api.get(client, path);
        assertThat(response.statusCode()).as(path + " " + response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private static JsonNode withoutTime(JsonNode overview) {
        ((tools.jackson.databind.node.ObjectNode) overview).remove("asOf");
        return overview;
    }

    private static JsonNode jobs(JsonNode overview, String kind) {
        for (JsonNode job : overview.get("jobs")) {
            if (job.get("kind").asString().equals(kind)) {
                return job;
            }
        }
        throw new AssertionError("no " + kind + " in " + overview.get("jobs"));
    }

    private static String assetId(V2Api api, String name) {
        return api.jdbc().sql("SELECT asset_id::text FROM catalog_assets WHERE name = :name")
                .param("name", name).query(String.class).single();
    }

    private static long count(V2Api api, String sql) {
        return api.jdbc().sql(sql).query(Long.class).single();
    }
}
