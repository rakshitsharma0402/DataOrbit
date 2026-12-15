package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.app.V2Api.Client;
import io.github.rakshitsharma0402.dataorbit.execution.application.DefaultMaintenanceTasks;
import io.github.rakshitsharma0402.dataorbit.execution.application.JobEngine;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * v2 ingestion end to end (#108): connectors, the three-phase upload under {@code /api/v2}, the ingestion
 * job, the atomic finalize (version, schema, lineage edge, request outcome, cleanup task, events), staging
 * cleanup and quarantine expiry with verified removal.
 */
class IngestionApiTest {

    private static final byte[] VALID = "id,name\n1,Ada\n2,Grace\n".getBytes(StandardCharsets.UTF_8);
    private static final byte[] INVALID = "id,name\n1,Ada,extra\n".getBytes(StandardCharsets.UTF_8);

    @Test
    void connectorsAreDiscoverable() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            HttpResponse<String> connectors = api.get(admin, "/api/v2/connectors");
            assertThat(connectors.statusCode()).isEqualTo(200);
            assertThat(connectors.body()).contains("\"connectorId\":\"file-upload\"", "\"direction\":\"SOURCE\"",
                    "PUSHED_CONTENT", "CLIENT_CHECKSUM");
            assertThat(api.get(null, "/api/v2/connectors").statusCode()).isEqualTo(401);
        }
    }

    @Test
    void aValidFileBecomesARegisteredVersionWithLineageAndItsStagingIsCleanedAfterTheCommit() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String base = "/api/v2/workspaces/" + workspace + "/ingestion-requests";

            // A lost response to create is retried safely with the same idempotency key.
            String body = V2Api.json(Map.of("connectorId", "file-upload", "originalFilename", "people.csv",
                    "declaredSizeBytes", VALID.length));
            String key = UUID.randomUUID().toString();
            HttpResponse<String> created = api.send("POST", base, body, admin, true, Map.of("Idempotency-Key", key));
            HttpResponse<String> replay = api.send("POST", base, body, admin, true, Map.of("Idempotency-Key", key));
            assertThat(created.statusCode()).isEqualTo(201);
            assertThat(replay.body()).isEqualTo(created.body());
            assertThat(replay.headers().firstValue("Idempotent-Replayed")).contains("true");
            String request = V2Api.field(created.body(), "requestId");
            assertThat(created.body()).contains("\"uploadState\":\"INITIALIZED\"", "\"formatId\":\"csv\"",
                    "\"targetAssetName\":\"people\"", "\"newAsset\":true", "\"disposition\":\"NONE\"");
            assertThat(count(api, "SELECT count(*) FROM ingestion_requests")).isEqualTo(1);

            // Submitting before the content is there is refused.
            assertThat(api.post(admin, base + "/" + request + "/submit", null).body()).contains("UPLOAD_INCOMPLETE");

            HttpResponse<String> uploaded = api.sendBytes(admin, "PUT", base + "/" + request + "/content", VALID,
                    Map.of("X-Content-SHA256", sha256(VALID)));
            assertThat(uploaded.statusCode()).isEqualTo(200);
            assertThat(uploaded.body()).contains("\"uploadState\":\"STAGED\"", "\"sha256\":\"" + sha256(VALID) + "\"");
            String stagedKey = api.jdbc().sql("SELECT staged_object_key FROM ingestion_requests").query(String.class).single();
            assertThat(stagedKey).startsWith("workspaces/" + workspace + "/ingestion/" + request + "/uploads/");
            assertThat(api.root.resolve(stagedKey)).hasBinaryContent(VALID);
            HttpResponse<String> again = api.sendBytes(admin, "PUT", base + "/" + request + "/content", VALID, Map.of());
            assertThat(again.statusCode()).isEqualTo(409);
            assertThat(again.body()).contains("UPLOAD_CONFLICT");

            String submitKey = UUID.randomUUID().toString();
            HttpResponse<String> submitted = api.send("POST", base + "/" + request + "/submit", null, admin, true,
                    Map.of("Idempotency-Key", submitKey));
            HttpResponse<String> resubmitted = api.send("POST", base + "/" + request + "/submit", null, admin, true,
                    Map.of("Idempotency-Key", submitKey));
            assertThat(submitted.statusCode()).isEqualTo(202);
            assertThat(resubmitted.body()).isEqualTo(submitted.body());
            assertThat(api.post(admin, base + "/" + request + "/submit", null).body()).contains("JOB_CONFLICT");
            String job = V2Api.field(submitted.body(), "jobId");
            assertThat(submitted.body()).contains("\"kind\":\"INGESTION\"", "\"state\":\"QUEUED\"");

            assertThat(api.app.getBean(JobEngine.class).runAvailable()).isEqualTo(1);

            String done = api.get(admin, base + "/" + request).body();
            assertThat(done).contains("\"disposition\":\"REGISTERED\"", "\"jobId\":\"" + job + "\"");
            assertThat(done).contains("\"jobState\":\"SUCCEEDED\"");
            assertThat(api.get(admin, base + "?uploadState=STAGED").body()).contains("\"requestId\":\"" + request + "\"");
            assertThat(api.get(admin, base + "?uploadState=RECOVERY_REQUIRED").body()).doesNotContain(request);
            assertThat(api.get(admin, base + "?uploadState=NOPE").statusCode()).isEqualTo(400);
            String version = V2Api.field(done, "resultVersionId");
            String asset = V2Api.field(done, "assetId");
            assertThat(api.get(admin, "/api/v2/workspaces/" + workspace + "/jobs/" + job).body())
                    .contains("\"state\":\"SUCCEEDED\"", "\"step\":\"STORING\"");
            String versionBody = api.get(admin, "/api/v2/workspaces/" + workspace + "/assets/" + asset + "/versions/1").body();
            assertThat(versionBody).contains("\"versionId\":\"" + version + "\"", "\"formatId\":\"csv\"");
            assertThat(api.get(admin, "/api/v2/workspaces/" + workspace + "/assets/" + asset).body())
                    .contains("\"name\":\"people\"");
            HttpResponse<String> content = api.get(admin,
                    "/api/v2/workspaces/" + workspace + "/assets/" + asset + "/versions/1/content");
            assertThat(content.body()).isEqualTo(new String(VALID, StandardCharsets.UTF_8));
            assertThat(api.get(admin, "/api/v2/workspaces/" + workspace + "/assets/" + asset + "/versions/1/schema")
                    .body()).contains("\"name\":\"id\"", "\"type\":\"INTEGER\"");

            // Version, lineage edge, request outcome and cleanup task committed together.
            assertThat(api.jdbc().sql("SELECT source_job_id::text FROM catalog_asset_versions WHERE version_id = :v::uuid")
                    .param("v", version).query(String.class).single()).isEqualTo(job);
            assertThat(api.jdbc().sql("""
                    SELECT relation || ' ' || source_label || ' ' || job_id FROM lineage_edges
                    WHERE target_version_id = :v::uuid""").param("v", version).query(String.class).list())
                    .containsExactly("INGESTED_FROM file-upload:people.csv " + job);
            assertThat(api.jdbc().sql("SELECT state FROM execution_maintenance_tasks WHERE task_type = 'STAGING_CLEANUP'")
                    .query(String.class).single()).isEqualTo("PENDING");
            assertThat(eventTypes(api)).contains("ingestion.request.initialized", "ingestion.upload.staged",
                    "execution.job.created", "catalog.asset.registered", "catalog.asset-version.registered",
                    "lineage.edges.recorded", "ingestion.request.completed", "execution.job.succeeded");

            // Lineage is append-only.
            assertThat(failsWithDatabaseError(() -> api.jdbc().sql("DELETE FROM lineage_edges").update())).isTrue();

            // Cleanup runs only after the commit, and removes the staged bytes after verifying them.
            assertThat(api.app.getBean(DefaultMaintenanceTasks.class).runDue().completed()).isEqualTo(1);
            assertThat(api.root.resolve(stagedKey)).doesNotExist();
            assertThat(content.statusCode()).isEqualTo(200);
        }
    }

    @Test
    void anotherFileForAnExistingAssetBecomesItsNextVersionWithASchemaChange() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String first = ingest(api, admin, workspace, Map.of("originalFilename", "people.csv"), VALID);
            String asset = V2Api.field(api.get(admin, path(workspace, first)).body(), "assetId");

            Map<String, Object> next = new LinkedHashMap<>();
            next.put("targetAssetId", asset);
            next.put("originalFilename", "people-2.csv");
            byte[] wider = "id,name,age\n1,Ada,36\n".getBytes(StandardCharsets.UTF_8);
            String second = ingest(api, admin, workspace, next, wider);
            String body = api.get(admin, path(workspace, second)).body();
            assertThat(body).contains("\"disposition\":\"REGISTERED\"", "\"newAsset\":false", "\"assetId\":\"" + asset + "\"");
            assertThat(api.get(admin, "/api/v2/workspaces/" + workspace + "/assets/" + asset + "/versions/2/schema")
                    .body()).contains("\"added\":[{\"name\":\"age\"");

            HttpResponse<String> taken = api.post(admin, "/api/v2/workspaces/" + workspace + "/ingestion-requests",
                    V2Api.json(Map.of("connectorId", "file-upload", "originalFilename", "people.csv")));
            assertThat(taken.statusCode()).isEqualTo(409);
            assertThat(taken.body()).contains("ASSET_NAME_TAKEN");
        }
    }

    @Test
    void anInvalidFileIsQuarantinedCompletesItsJobAndExpiresWithVerifiedRemoval() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String request = ingest(api, admin, workspace, Map.of("originalFilename", "broken.csv"), INVALID);

            String body = api.get(admin, path(workspace, request)).body();
            assertThat(body).contains("\"disposition\":\"QUARANTINED\"", "\"code\":\"INCONSISTENT_COLUMNS\"",
                    "\"quarantineExpiresAt\":");
            assertThat(body).doesNotContain("Ada");
            String job = V2Api.field(body, "jobId");
            assertThat(api.get(admin, "/api/v2/workspaces/" + workspace + "/jobs/" + job).body())
                    .contains("\"state\":\"SUCCEEDED\"", "\"step\":\"QUARANTINING\"");
            String quarantineKey = api.jdbc().sql("SELECT quarantine_object_key FROM ingestion_requests")
                    .query(String.class).single();
            assertThat(quarantineKey).startsWith("workspaces/" + workspace + "/jobs/" + job + "/").endsWith("/quarantine");
            assertThat(api.root.resolve(quarantineKey)).hasBinaryContent(INVALID);
            assertThat(count(api, "SELECT count(*) FROM catalog_assets")).isZero();
            assertThat(count(api, "SELECT count(*) FROM lineage_edges")).isZero();
            assertThat(eventTypes(api)).contains("ingestion.request.quarantined");

            DefaultMaintenanceTasks tasks = api.app.getBean(DefaultMaintenanceTasks.class);
            assertThat(tasks.runDue().completed()).isEqualTo(1); // staging cleanup; expiry not due yet
            assertThat(api.root.resolve(quarantineKey)).exists();

            api.jdbc().sql("UPDATE ingestion_requests SET quarantine_expires_at = now() - interval '1 minute'").update();
            api.jdbc().sql("UPDATE execution_maintenance_tasks SET due_at = now() - interval '1 minute'"
                    + " WHERE task_type = 'QUARANTINE_EXPIRY'").update();
            assertThat(tasks.runDue().completed()).isEqualTo(1);
            assertThat(api.root.resolve(quarantineKey)).doesNotExist();
            assertThat(api.get(admin, path(workspace, request)).body()).contains("\"disposition\":\"EXPIRED\"");
            assertThat(eventTypes(api)).contains("ingestion.request.expired");
        }
    }

    @Test
    void aChangedQuarantinedFileIsKeptAndItsExpiryBlocked() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String request = ingest(api, admin, workspace, Map.of("originalFilename", "broken.csv"), INVALID);
            String quarantineKey = api.jdbc().sql("SELECT quarantine_object_key FROM ingestion_requests")
                    .query(String.class).single();
            Files.write(api.root.resolve(quarantineKey), "tampered".getBytes(StandardCharsets.UTF_8));
            api.jdbc().sql("UPDATE ingestion_requests SET quarantine_expires_at = now() - interval '1 minute'").update();
            api.jdbc().sql("UPDATE execution_maintenance_tasks SET due_at = now() - interval '1 minute'").update();

            api.app.getBean(DefaultMaintenanceTasks.class).runDue();

            assertThat(api.root.resolve(quarantineKey)).exists();
            assertThat(api.jdbc().sql("SELECT state FROM execution_maintenance_tasks WHERE task_type = 'QUARANTINE_EXPIRY'")
                    .query(String.class).single()).isEqualTo("BLOCKED");
            assertThat(api.get(admin, path(workspace, request)).body()).contains("\"disposition\":\"QUARANTINED\"");
        }
    }

    @Test
    void rejectedUploadsReleaseTheirClaimSoTheClientCanSendAgain() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false", "dataorbit.ingestion.upload.max-bytes=1000")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String base = "/api/v2/workspaces/" + workspace + "/ingestion-requests";

            HttpResponse<String> tooLarge = api.post(admin, base, V2Api.json(Map.of("connectorId", "file-upload",
                    "originalFilename", "big.csv", "declaredSizeBytes", 1001)));
            assertThat(tooLarge.statusCode()).isEqualTo(413);
            assertThat(tooLarge.body()).contains("UPLOAD_TOO_LARGE");
            assertThat(api.post(admin, base, V2Api.json(Map.of("connectorId", "nope", "formatId", "csv")))
                    .body()).contains("connectorId");
            assertThat(api.post(admin, base, V2Api.json(Map.of("connectorId", "file-upload", "originalFilename", "x.bin")))
                    .body()).contains("FORMAT_NOT_SUPPORTED");

            String request = V2Api.field(api.post(admin, base, V2Api.json(Map.of("connectorId", "file-upload",
                    "originalFilename", "people.csv", "declaredSizeBytes", VALID.length))).body(), "requestId");
            String content = base + "/" + request + "/content";

            HttpResponse<String> mismatch = api.sendBytes(admin, "PUT", content, VALID,
                    Map.of("X-Content-SHA256", "0".repeat(64)));
            assertThat(mismatch.statusCode()).isEqualTo(422);
            assertThat(mismatch.body()).contains("CONTENT_CHECKSUM_MISMATCH");
            HttpResponse<String> shorter = api.sendBytes(admin, "PUT", content, "id\n".getBytes(StandardCharsets.UTF_8),
                    Map.of());
            assertThat(shorter.statusCode()).isEqualTo(409);
            assertThat(shorter.body()).contains("UPLOAD_INCOMPLETE");
            HttpResponse<String> over = api.sendBytes(admin, "PUT", content, new byte[1001], Map.of());
            assertThat(over.statusCode()).isEqualTo(413);
            assertThat(api.get(admin, base + "/" + request).body()).contains("\"uploadState\":\"INITIALIZED\"");
            try (var files = Files.walk(api.root)) {
                assertThat(files.filter(Files::isRegularFile).toList()).isEmpty();
            }

            HttpResponse<String> ok = api.sendBytes(admin, "PUT", content, VALID, Map.of());
            assertThat(ok.body()).contains("\"uploadState\":\"STAGED\"");
            assertThat(api.get(admin, base + "/" + UUID.randomUUID()).statusCode()).isEqualTo(404);
            assertThat(api.get(admin, base + "/not-a-uuid").body()).contains("INGESTION_REQUEST_NOT_FOUND");
        }
    }

    @Test
    void viewersCannotIngest() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            api.addMember(admin, workspace, api.createAccount(admin, "viewer", "viewer-password-1"), "VIEWER");
            Client viewer = api.signIn("viewer", "viewer-password-1");
            HttpResponse<String> refused = api.post(viewer, "/api/v2/workspaces/" + workspace + "/ingestion-requests",
                    V2Api.json(Map.of("connectorId", "file-upload", "originalFilename", "a.csv")));
            assertThat(refused.statusCode()).isEqualTo(403);
            assertThat(api.get(viewer, "/api/v2/workspaces/" + workspace + "/ingestion-requests").statusCode())
                    .isEqualTo(200);
        }
    }

    static String ingest(V2Api api, Client client, String workspace, Map<String, Object> fields, byte[] bytes)
            throws Exception {
        Map<String, Object> all = new LinkedHashMap<>(fields);
        all.put("connectorId", "file-upload");
        String base = "/api/v2/workspaces/" + workspace + "/ingestion-requests";
        HttpResponse<String> created = api.post(client, base, V2Api.json(all));
        if (created.statusCode() != 201) {
            throw new IllegalStateException("create returned " + created.statusCode() + ": " + created.body());
        }
        String request = V2Api.field(created.body(), "requestId");
        HttpResponse<String> uploaded = api.sendBytes(client, "PUT", base + "/" + request + "/content", bytes, Map.of());
        if (uploaded.statusCode() != 200) {
            throw new IllegalStateException("upload returned " + uploaded.statusCode() + ": " + uploaded.body());
        }
        HttpResponse<String> submitted = api.post(client, base + "/" + request + "/submit", null);
        if (submitted.statusCode() != 202) {
            throw new IllegalStateException("submit returned " + submitted.statusCode() + ": " + submitted.body());
        }
        api.app.getBean(JobEngine.class).runAvailable();
        return request;
    }

    private static String path(String workspace, String request) {
        return "/api/v2/workspaces/" + workspace + "/ingestion-requests/" + request;
    }

    private static long count(V2Api api, String sql) {
        return api.jdbc().sql(sql).query(Long.class).single();
    }

    private static List<String> eventTypes(V2Api api) {
        return api.jdbc().sql("SELECT event_type FROM platform_outbox ORDER BY event_sequence").query(String.class).list();
    }

    private static boolean failsWithDatabaseError(Runnable statement) {
        try {
            statement.run();
            return false;
        } catch (org.springframework.dao.DataAccessException e) {
            return true;
        }
    }

    static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
