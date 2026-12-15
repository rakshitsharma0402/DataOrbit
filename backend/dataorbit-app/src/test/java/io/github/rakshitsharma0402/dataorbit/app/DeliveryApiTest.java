package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.app.V2Api.Client;
import io.github.rakshitsharma0402.dataorbit.delivery.application.ExportJobHandler;
import io.github.rakshitsharma0402.dataorbit.execution.api.AttemptKeys;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobView;
import io.github.rakshitsharma0402.dataorbit.execution.api.Reconciliation;
import io.github.rakshitsharma0402.dataorbit.execution.application.JobEngine;
import io.github.rakshitsharma0402.dataorbit.execution.application.JobRepository;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.storage.api.JobArtifactObject;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectCondition;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectInspectionRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectWriteRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectWriteResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import java.io.ByteArrayInputStream;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * File export and verified download (#120): exports are recorded with destination, state, size and
 * checksum; downloads read the stored object once and refuse changed bytes; deleted versions can be
 * neither downloaded nor exported; an interrupted export attempt is reconciled from its evidence.
 */
class DeliveryApiTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final byte[] ORDERS = "order_id,region,amount\n1,north,12.5\n2,south,40\n"
            .getBytes(StandardCharsets.UTF_8);

    @Test
    void aVersionIsExportedVerifiedAndDownloadedWithItsChecksum() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String base = "/api/v2/workspaces/" + workspace;
            IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "orders.csv",
                    "targetAssetName", "Orders 2026"), ORDERS);
            String assetId = assetId(api);
            JsonNode version = JSON.readTree(api.get(admin, base + "/assets/" + assetId + "/versions/1").body());

            HttpResponse<String> requested = api.post(admin, base + "/assets/" + assetId + "/versions/1/exports",
                    "{\"destination\":\"FILE\"}");
            assertThat(requested.statusCode()).as(requested.body()).isEqualTo(202);
            JsonNode export = JSON.readTree(requested.body());
            String exportId = export.get("exportId").asString();
            assertThat(requested.headers().firstValue("Location")).hasValue(base + "/exports/" + exportId);
            assertThat(export.get("state").asString()).isEqualTo("REQUESTED");
            assertThat(export.get("jobState").asString()).isEqualTo("QUEUED");
            assertThat(export.get("destination").asString()).isEqualTo("FILE");
            assertThat(export.get("filename").asString()).isEqualTo("Orders-2026-v1.csv");
            assertThat(export.get("assetName").asString()).isEqualTo("Orders 2026");
            assertThat(export.get("versionNumber").asInt()).isEqualTo(1);
            assertThat(export.get("sha256").isNull()).isTrue();

            api.app.getBean(JobEngine.class).runAvailable();
            JsonNode done = JSON.readTree(api.get(admin, base + "/exports/" + exportId).body());
            assertThat(done.get("state").asString()).as(done.toString()).isEqualTo("COMPLETED");
            assertThat(done.get("jobState").asString()).isEqualTo("SUCCEEDED");
            assertThat(done.get("sizeBytes").asLong()).isEqualTo(ORDERS.length);
            assertThat(done.get("sha256").asString()).isEqualTo(version.get("sha256").asString())
                    .isEqualTo(IngestionApiTest.sha256(ORDERS));
            assertThat(done.get("finishedAt").isString()).isTrue();

            HttpResponse<byte[]> file = bytes(api, admin, base + "/exports/" + exportId + "/content");
            assertThat(file.statusCode()).isEqualTo(200);
            assertThat(file.body()).isEqualTo(ORDERS);
            assertThat(file.headers().firstValue("X-Content-SHA256")).hasValue(done.get("sha256").asString());
            assertThat(file.headers().firstValue("Content-Disposition").orElseThrow()).contains("Orders-2026-v1.csv");
            assertThat(bytes(api, admin, base + "/assets/" + assetId + "/versions/1/content").body()).isEqualTo(ORDERS);

            // History: newest first, filtered by version; the request body is optional.
            assertThat(api.post(admin, base + "/assets/" + assetId + "/versions/1/exports", null).statusCode())
                    .isEqualTo(202);
            JsonNode all = JSON.readTree(api.get(admin, base + "/exports").body());
            assertThat(all.get("items")).hasSize(2);
            assertThat(all.get("items").get(1).get("exportId").asString()).isEqualTo(exportId);
            assertThat(JSON.readTree(api.get(admin, base + "/exports?versionId=" + version.get("versionId").asString())
                    .body()).get("items")).hasSize(2);
            assertThat(JSON.readTree(api.get(admin, base + "/exports?versionId=" + UUID.randomUUID()).body())
                    .get("items")).isEmpty();
            assertThat(api.get(admin, base + "/exports?versionId=nope").statusCode()).isEqualTo(400);
            assertThat(api.get(admin, base + "/exports/" + UUID.randomUUID()).statusCode()).isEqualTo(404);
            assertThat(api.get(admin, base + "/exports/not-a-uuid").statusCode()).isEqualTo(404);
            assertThat(api.post(admin, base + "/assets/" + assetId + "/versions/1/exports",
                    "{\"destination\":\"FTP\"}").statusCode()).isEqualTo(400);

            assertThat(eventTypes(api)).contains("delivery.export.requested", "delivery.export.completed",
                    "delivery.download.served");

            // A viewer reads the history and downloads, but cannot export.
            String account = api.createAccount(admin, "viewer", "viewer-password-1234");
            api.addMember(admin, workspace, account, "VIEWER");
            Client viewer = api.signIn("viewer", "viewer-password-1234");
            assertThat(api.get(viewer, base + "/exports").statusCode()).isEqualTo(200);
            assertThat(bytes(api, viewer, base + "/exports/" + exportId + "/content").statusCode()).isEqualTo(200);
            HttpResponse<String> forbidden = api.post(viewer, base + "/assets/" + assetId + "/versions/1/exports", null);
            assertThat(forbidden.statusCode()).isEqualTo(403);

            // Another workspace sees none of it.
            String other = V2Api.field(api.post(admin, "/api/v2/workspaces",
                    V2Api.json(Map.of("slug", "delivery-other", "name", "Other"))).body(), "workspaceId");
            assertThat(api.get(admin, "/api/v2/workspaces/" + other + "/exports/" + exportId).statusCode())
                    .isEqualTo(404);
            assertThat(JSON.readTree(api.get(admin, "/api/v2/workspaces/" + other + "/exports").body()).get("items"))
                    .isEmpty();
        }
    }

    @Test
    void changedBytesAreNeverSentOrExported() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String base = "/api/v2/workspaces/" + workspace;
            IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "orders.csv",
                    "targetAssetName", "Orders 2026"), ORDERS);
            String assetId = assetId(api);
            Path stored = api.root.resolve(api.jdbc().sql("SELECT storage_object_key FROM catalog_asset_versions")
                    .query(String.class).single());
            byte[] changed = ORDERS.clone();
            changed[changed.length - 2] = '1';
            Files.write(stored, changed);

            HttpResponse<String> refused = api.get(admin, base + "/assets/" + assetId + "/versions/1/content");
            assertThat(refused.statusCode()).isEqualTo(409);
            assertThat(refused.body()).contains("STORED_OBJECT_CHANGED").doesNotContain(api.root.toString());

            String exportId = JSON.readTree(api.post(admin, base + "/assets/" + assetId + "/versions/1/exports", null)
                    .body()).get("exportId").asString();
            api.app.getBean(JobEngine.class).runAvailable();
            JsonNode failed = JSON.readTree(api.get(admin, base + "/exports/" + exportId).body());
            assertThat(failed.get("state").asString()).isEqualTo("FAILED");
            assertThat(failed.get("failureCode").asString()).isEqualTo("STORED_OBJECT_CHANGED");
            assertThat(failed.get("jobState").asString()).isEqualTo("FAILED");
            assertThat(api.get(admin, base + "/exports/" + exportId + "/content").body())
                    .contains("EXPORT_NOT_DOWNLOADABLE");
            try (var files = Files.walk(api.root.resolve("workspaces"))) {
                assertThat(files.filter(p -> p.toString().contains("/jobs/")).filter(Files::isRegularFile).toList())
                        .isEmpty();
            }
            assertThat(eventTypes(api)).contains("delivery.export.failed");
        }
    }

    @Test
    void deletedVersionsCanBeNeitherDownloadedNorExported() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String base = "/api/v2/workspaces/" + workspace;
            IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "orders.csv",
                    "targetAssetName", "orders"), ORDERS);
            String assetId = assetId(api);
            String exportId = JSON.readTree(api.post(admin, base + "/assets/" + assetId + "/versions/1/exports", null)
                    .body()).get("exportId").asString();
            api.app.getBean(JobEngine.class).runAvailable();
            assertThat(api.delete(admin, base + "/assets/" + assetId + "/versions/1").statusCode()).isEqualTo(202);

            HttpResponse<String> version = api.get(admin, base + "/assets/" + assetId + "/versions/1/content");
            assertThat(version.statusCode()).isEqualTo(409);
            assertThat(version.body()).contains("VERSION_NOT_DOWNLOADABLE");
            HttpResponse<String> export = api.get(admin, base + "/exports/" + exportId + "/content");
            assertThat(export.statusCode()).isEqualTo(409);
            assertThat(export.body()).contains("EXPORT_NOT_DOWNLOADABLE");
            HttpResponse<String> again = api.post(admin, base + "/assets/" + assetId + "/versions/1/exports", null);
            assertThat(again.statusCode()).isEqualTo(409);
            assertThat(again.body()).contains("VERSION_NOT_DOWNLOADABLE");
            assertThat(JSON.readTree(api.get(admin, base + "/exports/" + exportId).body()).get("state").asString())
                    .isEqualTo("COMPLETED");
        }
    }

    @Test
    void anInterruptedExportAttemptIsReconciledFromItsEvidence() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String base = "/api/v2/workspaces/" + workspace;
            IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "orders.csv",
                    "targetAssetName", "orders"), ORDERS);
            String assetId = assetId(api);
            JsonNode export = JSON.readTree(api.post(admin, base + "/assets/" + assetId + "/versions/1/exports", null)
                    .body());
            JobId jobId = JobId.parse(export.get("jobId").asString());
            JobRepository.Claimed claimed = api.app.getBean(JobEngine.class).claimNext().orElseThrow();
            assertThat(claimed.job().jobId()).isEqualTo(jobId);
            JobView job = claimed.job();
            UUID key = AttemptKeys.of(jobId, 1);
            ExportJobHandler handler = api.app.getBean(ExportJobHandler.class);
            StorageService storage = api.app.getBean(StorageService.class);

            // Nothing written yet: clean.
            assertThat(handler.reconcile(job, 1, key)).isEqualTo(Reconciliation.clean());

            // The attempt wrote the version's exact bytes before stopping: proven its own, removed, clean.
            ObjectWriteResult written = storage.write(new ObjectWriteRequest(new JobArtifactObject(
                    UUID.fromString(workspace), jobId.value(), key, ExportJobHandler.ARTIFACT), ORDERS.length),
                    new ByteArrayInputStream(ORDERS));
            assertThat(handler.reconcile(job, 1, key)).isEqualTo(Reconciliation.clean());
            assertThat(storage.inspectObject(new ObjectInspectionRequest(written.reference())).condition())
                    .isEqualTo(ObjectCondition.MISSING);

            // Other bytes at the attempt's key are kept for review.
            ObjectWriteResult other = storage.write(new ObjectWriteRequest(new JobArtifactObject(
                    UUID.fromString(workspace), jobId.value(), key, ExportJobHandler.ARTIFACT), 10),
                    new ByteArrayInputStream("different\n".getBytes(StandardCharsets.UTF_8)));
            assertThat(handler.reconcile(job, 1, key)).isInstanceOf(Reconciliation.Uncertain.class);
            assertThat(storage.inspectObject(new ObjectInspectionRequest(other.reference())).condition())
                    .isEqualTo(ObjectCondition.FINALIZED);
        }
    }

    private static String assetId(V2Api api) {
        return api.jdbc().sql("SELECT asset_id::text FROM catalog_assets").query(String.class).single();
    }

    private static HttpResponse<byte[]> bytes(V2Api api, Client client, String path) throws Exception {
        return api.http.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create(api.base + path))
                .header("Cookie", "DATAORBIT_SESSION=" + client.token()).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
    }

    private static List<String> eventTypes(V2Api api) {
        return api.jdbc().sql("SELECT event_type FROM platform_outbox ORDER BY event_sequence").query(String.class).list();
    }
}
