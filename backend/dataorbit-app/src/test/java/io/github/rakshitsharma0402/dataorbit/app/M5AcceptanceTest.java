package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.app.V2Api.Client;
import io.github.rakshitsharma0402.dataorbit.execution.application.JobEngine;
import io.github.rakshitsharma0402.dataorbit.kernel.infrastructure.OutboxRelay;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Acceptance evidence of V2 Milestone 5 (#123, book 9.8 and 9.12): users see how a dataset was
 * created and transformed, deliver results, and review who did what. A CSV is ingested and a SQL
 * pipeline derives a Parquet output from it; the output is followed back through the lineage API to
 * the uploaded file, the run's provenance names both, and the source cannot be deleted while the
 * output depends on it; the output is exported and downloaded with its checksum; the audit log shows
 * each of these actions by its actor; and the overview counts them.
 */
class M5AcceptanceTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final byte[] ORDERS = ("order_id,region,amount\n1,north,12.5\n2,south,40\n3,north,7.5\n"
            + "4,east,3\n5,south,60\n6,north,30\n").getBytes(StandardCharsets.UTF_8);

    @Test
    void anOutputIsFollowedToItsSourceDeliveredAndAudited() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String base = "/api/v2/workspaces/" + workspace;
            String adminId = api.jdbc().sql("SELECT account_id::text FROM identity_accounts WHERE username = 'admin'")
                    .query(String.class).single();

            // Created and transformed: an ingested CSV and a SQL pipeline over it.
            IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "orders.csv",
                    "targetAssetName", "orders"), ORDERS);
            String pipelineId = PipelineRunTest.create(api, admin, workspace, """
                    schemaVersion: 1
                    name: regional-totals
                    parameters:
                      minimum: { type: number, required: true }
                    inputs:
                      orders: { asset: orders }
                    outputs:
                      totals: { asset: regional-totals, format: parquet }
                    nodes:
                      - id: totals_by_region
                        type: sql
                        inputs: [orders]
                        query: >-
                          SELECT region, count(*) AS orders, sum(amount) AS total FROM orders
                          WHERE amount >= $minimum GROUP BY region ORDER BY region
                      - id: save
                        type: write
                        inputs: [totals_by_region]
                        output: totals
                    """);
            String runId = PipelineRunTest.startRun(api, admin, workspace, pipelineId, Map.of("minimum", 10))
                    .get("runId").asString();
            api.app.getBean(JobEngine.class).runAvailable();
            JsonNode run = PipelineRunTest.run(api, admin, workspace, pipelineId, runId);
            assertThat(run.get("state").asString()).as(run.toString()).isEqualTo("SUCCEEDED");
            String output = PipelineRunTest.step(run.get("steps"), "save").get("outputAssetId").asString();
            String source = api.jdbc().sql("SELECT asset_id::text FROM catalog_assets WHERE name = 'orders'")
                    .query(String.class).single();

            // Followed back: output version 1 <- orders version 1 <- the uploaded file.
            JsonNode upstream = read(api, admin, base + "/assets/" + output + "/versions/1/lineage?direction=UPSTREAM");
            assertThat(upstream.get("truncated").asBoolean()).isFalse();
            assertThat(names(upstream.get("nodes"))).containsExactlyInAnyOrder("regional-totals 1", "orders 1");
            JsonNode derived = edge(upstream, "DERIVED_FROM");
            JsonNode ingested = edge(upstream, "INGESTED_FROM");
            assertThat(derived.get("jobId").asString()).isEqualTo(runId);
            assertThat(derived.get("nodeId").asString()).isEqualTo("save");
            assertThat(ingested.get("targetVersionId").asString()).isEqualTo(derived.get("sourceVersionId").asString());
            assertThat(ingested.get("sourceLabel").asString()).contains("orders.csv");
            // And forward again from the source, and the run's provenance.
            JsonNode downstream = read(api, admin, base + "/assets/" + source + "/versions/1/lineage?direction=DOWNSTREAM");
            assertThat(names(downstream.get("nodes"))).contains("regional-totals 1");
            JsonNode provenance = read(api, admin, base + "/jobs/" + runId + "/lineage");
            assertThat(names(provenance.get("nodes"))).containsExactlyInAnyOrder("regional-totals 1", "orders 1");
            // The source is kept while the output depends on it.
            HttpResponse<String> refused = api.delete(admin, base + "/assets/" + source + "/versions/1");
            assertThat(refused.statusCode()).isEqualTo(409);
            assertThat(refused.body()).contains("VERSION_IN_USE");

            // Delivered: exported, verified and downloaded with its checksum.
            JsonNode version = read(api, admin, base + "/assets/" + output + "/versions/1");
            String exportId = JSON.readTree(api.post(admin, base + "/assets/" + output + "/versions/1/exports",
                    "{\"destination\":\"FILE\"}").body()).get("exportId").asString();
            api.app.getBean(JobEngine.class).runAvailable();
            JsonNode export = read(api, admin, base + "/exports/" + exportId);
            assertThat(export.get("state").asString()).isEqualTo("COMPLETED");
            assertThat(export.get("sha256").asString()).isEqualTo(version.get("sha256").asString());
            HttpResponse<byte[]> file = api.http.send(HttpRequest.newBuilder(URI.create(api.base + base + "/exports/"
                    + exportId + "/content")).header("Cookie", "DATAORBIT_SESSION=" + admin.token()).GET().build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            assertThat(file.statusCode()).isEqualTo(200);
            assertThat(file.headers().firstValue("X-Content-SHA256")).hasValue(export.get("sha256").asString());
            assertThat(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(file.body())))
                    .isEqualTo(export.get("sha256").asString());
            assertThat(file.body()).hasSize(version.get("sizeBytes").asInt());

            // Reviewed: who did what, in the audit log.
            api.app.getBean(OutboxRelay.class).deliverPending();
            JsonNode audit = read(api, admin, base + "/audit-log?actor=" + adminId);
            List<String> actions = new ArrayList<>();
            audit.get("items").forEach(item -> actions.add(item.get("action").asString()));
            assertThat(actions).contains("pipelines.pipeline.created", "pipelines.run.requested",
                    "delivery.export.requested", "delivery.download.served");
            JsonNode download = read(api, admin, base + "/audit-log?action=delivery.download.served").get("items").get(0);
            assertThat(download.get("actorAccountId").asString()).isEqualTo(adminId);
            assertThat(read(api, admin, base + "/audit-log?action=delivery.export.completed").get("items")).hasSize(1);
            assertThat(read(api, admin, "/api/v2/audit-log?action=identity.login.succeeded&actor=" + adminId)
                    .get("items")).isNotEmpty();

            // The overview counts it all.
            JsonNode overview = read(api, admin, base + "/overview");
            assertThat(overview.get("assets").asLong()).isEqualTo(2);
            assertThat(overview.get("availableVersions").asLong()).isEqualTo(2);
            assertThat(overview.get("storageBytes").asLong())
                    .isEqualTo(ORDERS.length + version.get("sizeBytes").asLong());
            Map<String, Long> succeeded = new java.util.TreeMap<>();
            overview.get("jobs").forEach(job -> succeeded.put(job.get("kind").asString(), job.get("succeeded").asLong()));
            assertThat(succeeded).containsEntry("INGESTION", 1L).containsEntry("PIPELINE_RUN", 1L)
                    .containsEntry("EXPORT", 1L);
        }
    }

    private static JsonNode read(V2Api api, Client client, String path) throws Exception {
        HttpResponse<String> response = api.get(client, path);
        assertThat(response.statusCode()).as(path + " " + response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private static List<String> names(JsonNode nodes) {
        List<String> names = new ArrayList<>();
        nodes.forEach(node -> names.add(node.get("assetName").asString() + " " + node.get("versionNumber").asInt()));
        return names;
    }

    private static JsonNode edge(JsonNode graph, String relation) {
        for (JsonNode edge : graph.get("edges")) {
            if (edge.get("relation").asString().equals(relation)) {
                return edge;
            }
        }
        throw new AssertionError("no " + relation + " edge in " + graph);
    }
}
