package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.app.V2Api.Client;
import io.github.rakshitsharma0402.dataorbit.execution.application.JobEngine;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The lineage API (#119): upstream, downstream and run provenance from recorded operations, the
 * deletion guard, workspace isolation, deleted versions on the graph, and the lineage budget of
 * specification 08 (depth 5 over 10,000 edges, p95 at most 200 ms), written to
 * {@code target/lineage-budget-report.txt}.
 */
class LineageApiTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Path REPORT = Path.of("target", "lineage-budget-report.txt");
    private static final String ORDERS = "order_id,region,amount\n1,north,12.5\n2,south,40\n3,north,7.5\n";

    @Test
    void anOutputIsFollowedBackToItsSourceAndForward() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String base = "/api/v2/workspaces/" + workspace;
            IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "orders.csv",
                    "targetAssetName", "orders"), ORDERS.getBytes(StandardCharsets.UTF_8));
            String ordersId = assetId(api, admin, workspace, "orders");
            String pipelineId = PipelineRunTest.create(api, admin, workspace, """
                    schemaVersion: 1
                    name: north-orders
                    inputs:
                      orders: { asset: orders }
                    outputs:
                      north: { asset: north-orders, format: csv }
                    nodes:
                      - id: only_north
                        type: transform
                        inputs: [orders]
                        operation: { filter: [ { column: region, op: eq, value: north } ] }
                      - id: save
                        type: write
                        inputs: [only_north]
                        output: north
                    """);
            String runId = PipelineRunTest.startRun(api, admin, workspace, pipelineId, Map.of()).get("runId").asString();
            api.app.getBean(JobEngine.class).runAvailable();
            assertThat(PipelineRunTest.run(api, admin, workspace, pipelineId, runId).get("state").asString())
                    .isEqualTo("SUCCEEDED");
            String northId = assetId(api, admin, workspace, "north-orders");
            JsonNode orders = JSON.readTree(api.get(admin, base + "/assets/" + ordersId + "/versions/1").body());
            JsonNode north = JSON.readTree(api.get(admin, base + "/assets/" + northId + "/versions/1").body());

            // Upstream of the output: derived from orders v1, which was ingested from the uploaded file.
            JsonNode up = graph(api, admin, base + "/assets/" + northId + "/versions/1/lineage?direction=UPSTREAM");
            assertThat(up.get("rootVersionId").asString()).isEqualTo(north.get("versionId").asString());
            assertThat(up.get("truncated").asBoolean()).isFalse();
            assertThat(up.get("edges")).hasSize(2);
            JsonNode derived = up.get("edges").get(0);
            assertThat(derived.get("relation").asString()).isEqualTo("DERIVED_FROM");
            assertThat(derived.get("sourceVersionId").asString()).isEqualTo(orders.get("versionId").asString());
            assertThat(derived.get("jobId").asString()).isEqualTo(runId);
            assertThat(derived.get("nodeId").asString()).isEqualTo("save");
            JsonNode ingested = up.get("edges").get(1);
            assertThat(ingested.get("relation").asString()).isEqualTo("INGESTED_FROM");
            assertThat(ingested.get("sourceLabel").asString()).contains("orders.csv");
            assertThat(ingested.get("targetVersionId").asString()).isEqualTo(orders.get("versionId").asString());
            assertThat(up.get("nodes")).extracting(n -> n.get("assetName").asString() + " v" + n.get("versionNumber").asInt()
                    + " " + n.get("state").asString()).containsExactly("north-orders v1 AVAILABLE", "orders v1 AVAILABLE");

            // Depth 1 stops at the direct source; downstream of the source reaches the output.
            assertThat(graph(api, admin, base + "/assets/" + northId + "/versions/1/lineage?direction=UPSTREAM&depth=1")
                    .get("edges")).hasSize(1);
            JsonNode down = graph(api, admin, base + "/assets/" + ordersId + "/versions/1/lineage?direction=DOWNSTREAM");
            assertThat(down.get("edges")).extracting(e -> e.get("targetVersionId").asString())
                    .containsExactly(north.get("versionId").asString());
            assertThat(graph(api, admin, base + "/assets/" + ordersId + "/versions/1/lineage").get("edges")).hasSize(2);

            // Run provenance: what the run read and created.
            JsonNode run = graph(api, admin, base + "/jobs/" + runId + "/lineage");
            assertThat(run.get("edges")).hasSize(1);
            assertThat(run.get("nodes")).hasSize(2);
            JsonNode ingestion = graph(api, admin, base + "/jobs/" + orders.get("sourceJobId").asString() + "/lineage");
            assertThat(ingestion.get("edges").get(0).get("relation").asString()).isEqualTo("INGESTED_FROM");

            // The source cannot be deleted while the output is available; once the output is deleted it
            // can, and both stay on the graph as deleted versions.
            HttpResponse<String> refused = api.delete(admin, base + "/assets/" + ordersId + "/versions/1");
            assertThat(refused.statusCode()).isEqualTo(409);
            assertThat(refused.body()).contains("VERSION_IN_USE").contains("1 available version was created from it");
            assertThat(api.delete(admin, base + "/assets/" + northId + "/versions/1").statusCode()).isEqualTo(202);
            assertThat(api.delete(admin, base + "/assets/" + ordersId + "/versions/1").statusCode()).isEqualTo(202);
            JsonNode after = graph(api, admin, base + "/assets/" + northId + "/versions/1/lineage");
            assertThat(after.get("nodes")).extracting(n -> n.get("state").asString()).containsOnly("DELETED");

            // Bad parameters.
            String lineage = base + "/assets/" + northId + "/versions/1/lineage";
            assertThat(api.get(admin, lineage + "?depth=0").statusCode()).isEqualTo(400);
            assertThat(api.get(admin, lineage + "?depth=11").statusCode()).isEqualTo(400);
            assertThat(api.get(admin, lineage + "?direction=SIDEWAYS").statusCode()).isEqualTo(400);
            assertThat(api.get(admin, lineage + "?colour=red").statusCode()).isEqualTo(400);
            assertThat(api.get(admin, base + "/assets/" + northId + "/versions/9/lineage").statusCode()).isEqualTo(404);
            assertThat(api.get(admin, base + "/jobs/" + UUID.randomUUID() + "/lineage").statusCode()).isEqualTo(404);
        }
    }

    @Test
    void lineageNeverCrossesWorkspaces() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "orders.csv",
                    "targetAssetName", "orders"), ORDERS.getBytes(StandardCharsets.UTF_8));
            String ordersId = assetId(api, admin, workspace, "orders");
            String sourceJob = JSON.readTree(api.get(admin, "/api/v2/workspaces/" + workspace + "/assets/" + ordersId
                    + "/versions/1").body()).get("sourceJobId").asString();
            String other = V2Api.field(api.post(admin, "/api/v2/workspaces",
                    V2Api.json(Map.of("slug", "lineage-other", "name", "Other"))).body(), "workspaceId");

            // The same asset and job through another workspace's path do not exist there.
            HttpResponse<String> asset = api.get(admin, "/api/v2/workspaces/" + other + "/assets/" + ordersId
                    + "/versions/1/lineage");
            assertThat(asset.statusCode()).isEqualTo(404);
            assertThat(asset.body()).contains("ASSET_NOT_FOUND");
            assertThat(api.get(admin, "/api/v2/workspaces/" + other + "/jobs/" + sourceJob + "/lineage").statusCode())
                    .isEqualTo(404);

            // A member of the other workspace only cannot read this one's lineage at all.
            String account = api.createAccount(admin, "viewer", "viewer-password-1234");
            api.addMember(admin, other, account, "VIEWER");
            Client viewer = api.signIn("viewer", "viewer-password-1234");
            HttpResponse<String> denied = api.get(viewer, "/api/v2/workspaces/" + workspace + "/assets/" + ordersId
                    + "/versions/1/lineage");
            assertThat(denied.statusCode()).isEqualTo(404);
            assertThat(denied.body()).contains("WORKSPACE_NOT_FOUND");
        }
    }

    /**
     * Specification 08: the lineage graph (upstream and downstream, depth 5) over 10,000 edges. The
     * lineage is generated: 500 assets of 11 versions in layers, each version after the first layer
     * derived from two versions of the layer before.
     */
    @Test
    void theLineageBudgetIsMeasuredOverTenThousandEdges() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "seed.csv",
                    "targetAssetName", "seed"), ORDERS.getBytes(StandardCharsets.UTF_8));
            generate(api, workspace, 500, 11);
            long edges = api.jdbc().sql("SELECT count(*) FROM lineage_edges").query(Long.class).single();
            assertThat(edges).isGreaterThanOrEqualTo(10_000);

            String middle = assetId(api, admin, workspace, "gen-250");
            String path = "/api/v2/workspaces/" + workspace + "/assets/" + middle + "/versions/6/lineage?depth=5";
            int warmUp = 10;
            int measured = 100;
            List<Double> millis = new ArrayList<>();
            int edgesReturned = 0;
            for (int i = 0; i < warmUp + measured; i++) {
                long start = System.nanoTime();
                HttpResponse<String> response = api.get(admin, path);
                long took = System.nanoTime() - start;
                assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
                if (i >= warmUp) {
                    millis.add(took / 1e6);
                }
                edgesReturned = JSON.readTree(response.body()).get("edges").size();
            }
            List<Double> sorted = millis.stream().sorted().toList();
            double p50 = sorted.get(sorted.size() / 2);
            double p95 = sorted.get((int) Math.ceil(sorted.size() * 0.95) - 1);
            String text = String.format(Locale.ROOT, """
                    DataOrbit lineage budget (LineageApiTest, specification 08)
                    generated lineage: %,d edges, 500 assets x 11 versions, two sources per derived version
                    query: GET .../versions/6/lineage?depth=5 (upstream and downstream), %d edges returned
                    %d requests after %d warm-up requests: p50 %.1f ms, p95 %.1f ms, max %.1f ms   [budget: p95 <= 200 ms]
                    java: %s, %s %s, %d processors
                    """, edges, edgesReturned, measured, warmUp, p50, p95, sorted.getLast(), Runtime.version(),
                    System.getProperty("os.name"), System.getProperty("os.arch"), Runtime.getRuntime().availableProcessors());
            System.out.println(text);
            if (Files.isDirectory(REPORT.getParent())) {
                Files.writeString(REPORT, text, StandardCharsets.UTF_8);
            }
            assertThat(edgesReturned).isGreaterThan(50);
            assertThat(p95).isLessThanOrEqualTo(200);
        }
    }

    /**
     * Inserts {@code assets} assets of {@code layers} versions each, copied from the seed version's
     * storage fields, and their lineage: version L of asset i is derived from version L-1 of assets
     * i and i+37.
     */
    private static void generate(V2Api api, String workspace, int assets, int layers) {
        UUID ws = UUID.fromString(workspace);
        api.jdbc().sql("""
                INSERT INTO catalog_assets (asset_id, workspace_id, name, asset_type, state, created_at, updated_at)
                SELECT gen_random_uuid(), :ws, 'gen-' || i, 'DATASET', 'ACTIVE', now(), now()
                FROM generate_series(0, :n - 1) AS i
                """).param("ws", ws).param("n", assets).update();
        api.jdbc().sql("""
                INSERT INTO catalog_asset_versions (version_id, asset_id, workspace_id, version_number, format_id,
                        storage_provider, storage_object_key, size_bytes, sha256, storage_tier, policy_id,
                        policy_revision, state, created_at)
                SELECT gen_random_uuid(), a.asset_id, a.workspace_id, l, s.format_id, s.storage_provider,
                       'generated/' || a.asset_id || '/' || l, s.size_bytes, s.sha256, s.storage_tier, s.policy_id,
                       s.policy_revision, 'AVAILABLE', now()
                FROM catalog_assets a CROSS JOIN generate_series(1, :layers) AS l
                CROSS JOIN (SELECT * FROM catalog_asset_versions LIMIT 1) s
                WHERE a.name LIKE 'gen-%'
                """).param("layers", layers).update();
        api.jdbc().sql("""
                WITH v AS (
                    SELECT v.version_id, v.version_number AS layer, substring(a.name FROM 5)::int AS i
                    FROM catalog_asset_versions v JOIN catalog_assets a ON a.asset_id = v.asset_id
                    WHERE a.name LIKE 'gen-%'
                ), job AS (SELECT job_id FROM execution_jobs LIMIT 1)
                INSERT INTO lineage_edges (edge_id, workspace_id, source_version_id, target_version_id, job_id,
                        relation, pipeline_version_id, node_id, recorded_at)
                SELECT gen_random_uuid(), :ws, s.version_id, t.version_id, job.job_id, 'DERIVED_FROM',
                       gen_random_uuid(), 'generated', now()
                FROM v t JOIN v s ON s.layer = t.layer - 1 AND (s.i = t.i OR s.i = (t.i + 37) % :n)
                CROSS JOIN job
                """).param("ws", ws).param("n", assets).update();
        api.jdbc().sql("ANALYZE lineage_edges").update();
    }

    private static JsonNode graph(V2Api api, Client client, String path) throws Exception {
        HttpResponse<String> response = api.get(client, path);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private static String assetId(V2Api api, Client client, String workspace, String name) throws Exception {
        JsonNode found = JSON.readTree(api.get(client, "/api/v2/workspaces/" + workspace + "/assets?q=" + name
                + "&size=100").body());
        for (JsonNode asset : found.get("items")) {
            if (asset.get("name").asString().equals(name)) {
                return asset.get("assetId").asString();
            }
        }
        throw new IllegalStateException("no asset " + name);
    }
}
