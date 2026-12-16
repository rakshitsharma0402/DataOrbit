package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.app.V2Api.Client;
import io.github.rakshitsharma0402.dataorbit.execution.application.JobEngine;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The v2 security checks of release verification (#127, book 8.14), carried over from V1's
 * {@code SecurityEndToEndTest} (SEC-01 to SEC-07) to {@code /api/v2} and its workspace object keys.
 * Each test starts the real application over HTTP on a temporary schema and storage root.
 * Authentication, CSRF, roles and workspace isolation have their own tests (see
 * {@code docs/testing/v2-test-report.md}, M6, security review).
 */
@ExtendWith(OutputCaptureExtension.class)
class SecurityV2Test {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final byte[] ORDERS = "region,amount\nnorth,10\nsouth,20\n".getBytes(StandardCharsets.UTF_8);

    @Test
    void sec01_aHostileFilenameNeverBecomesAPath() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            Path outside = api.root.getParent();
            List<String> before = listing(outside);
            List<String> names = List.of("../../escape.csv", "a/../../b.csv", "/etc/passwd", "C:\\Windows\\x.csv",
                    "back\\slash.csv", "%2e%2e%2fencoded.csv", "rtl\u202Ecod.csv");
            int index = 0;
            for (String name : names) {
                String request = ingest(api, admin, workspace, name, "sec01-" + index++);
                assertThat(api.get(admin, ingestion(workspace) + "/" + request).body())
                        .as(name).contains("\"disposition\":\"REGISTERED\"");
            }
            List<String> keys = api.jdbc().sql("SELECT storage_object_key FROM catalog_asset_versions")
                    .query(String.class).list();
            assertThat(keys).hasSize(names.size()).allSatisfy(key -> {
                assertThat(key).startsWith("workspaces/" + workspace + "/").doesNotContain("..", "\\", "escape",
                        "passwd", "Windows", "slash", "encoded", "\u202E");
            });
            assertThat(listing(outside)).isEqualTo(before);
            try (Stream<Path> files = Files.walk(api.root)) {
                assertThat(files.filter(Files::isRegularFile)).allSatisfy(file ->
                        assertThat(file.toRealPath().startsWith(api.root)).isTrue());
            }
            for (String asset : assetIds(api)) {
                HttpResponse<byte[]> download = bytes(api, admin,
                        "/api/v2/workspaces/" + workspace + "/assets/" + asset + "/versions/1/content");
                assertThat(download.statusCode()).isEqualTo(200);
                assertThat(download.body()).isEqualTo(ORDERS);
                String disposition = download.headers().firstValue("Content-Disposition").orElseThrow();
                assertThat(disposition).startsWith("attachment;").doesNotContain("/", "\\", "\r", "\n", "\u202E");
            }

            for (String name : List.of("crlf\r\nInjected: yes.csv", "tab\t.csv", "nul\u0000.csv")) {
                HttpResponse<String> refused = api.post(admin, ingestion(workspace),
                        JSON.writeValueAsString(Map.of("connectorId", "file-upload", "originalFilename", name)));
                assertThat(refused.statusCode()).as(name).isEqualTo(400);
                assertSafeError(api, refused.body());
            }
            assertThat(count(api, "SELECT count(*) FROM ingestion_requests")).isEqualTo(names.size());
        }
    }

    @Test
    void sec02_anIdInTheUrlIsNeverUsedAsAPath() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String base = "/api/v2/workspaces/" + workspace;
            List<String> before = listing(api.root);
            long requests = count(api, "SELECT count(*) FROM ingestion_requests");
            for (String id : List.of("..", "%2e%2e%2f", "%2e%2e%5c", "not-a-uuid", "zzzzzzzz-zzzz-zzzz-zzzz-zzzzzzzzzzzz",
                    "%00", "..%2f..%2fetc%2fpasswd")) {
                List<HttpResponse<String>> responses = List.of(
                        api.get(admin, base + "/assets/" + id),
                        api.get(admin, base + "/assets/" + id + "/versions/1/content"),
                        api.get(admin, "/api/v2/workspaces/" + id + "/assets"),
                        api.sendBytes(admin, "PUT", base + "/ingestion-requests/" + id + "/content", ORDERS, Map.of()),
                        api.post(admin, base + "/ingestion-requests/" + id + "/submit", null),
                        api.get(admin, base + "/exports/" + id + "/content"));
                for (HttpResponse<String> response : responses) {
                    assertThat(response.statusCode()).as(id + " " + response.uri()).isIn(400, 404);
                    assertSafeError(api, response.body());
                }
            }
            assertThat(count(api, "SELECT count(*) FROM ingestion_requests")).isEqualTo(requests);
            assertThat(listing(api.root)).isEqualTo(before);
        }
    }

    @Test
    void sec03_aSymlinkedWorkspaceDirectoryIsNeverFollowed() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            Path elsewhere = Files.createTempDirectory("dataorbit-elsewhere");
            try {
                Files.createDirectories(api.root.resolve("workspaces"));
                Files.createSymbolicLink(api.root.resolve("workspaces").resolve(workspace), elsewhere);

                Map<String, Object> fields = new LinkedHashMap<>();
                fields.put("connectorId", "file-upload");
                fields.put("originalFilename", "orders.csv");
                HttpResponse<String> created = api.post(admin, ingestion(workspace), JSON.writeValueAsString(fields));
                assertThat(created.statusCode()).isEqualTo(201);
                String request = V2Api.field(created.body(), "requestId");
                HttpResponse<String> uploaded = api.sendBytes(admin, "PUT", ingestion(workspace) + "/" + request + "/content",
                        ORDERS, Map.of());
                assertThat(uploaded.statusCode()).isGreaterThanOrEqualTo(400);
                assertSafeError(api, uploaded.body());

                try (Stream<Path> written = Files.walk(elsewhere)) {
                    assertThat(written.filter(Files::isRegularFile)).isEmpty();
                }
                assertThat(count(api, "SELECT count(*) FROM catalog_asset_versions")).isZero();
            } finally {
                Files.deleteIfExists(api.root.resolve("workspaces").resolve(workspace));
                deleteTree(elsewhere);
            }
        }
    }

    @Test
    void sec04_aStoredObjectReplacedByASymlinkIsNeverServedOrExported() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            ingest(api, admin, workspace, "orders.csv", "orders");
            String asset = assetIds(api).getFirst();
            Path stored = api.root.resolve(api.jdbc().sql("SELECT storage_object_key FROM catalog_asset_versions")
                    .query(String.class).single());
            Path elsewhere = Files.createTempFile("dataorbit-same-bytes", ".csv");
            try {
                Files.write(elsewhere, ORDERS);
                Files.delete(stored);
                Files.createSymbolicLink(stored, elsewhere);
                String base = "/api/v2/workspaces/" + workspace + "/assets/" + asset + "/versions/1";

                HttpResponse<String> refused = api.get(admin, base + "/content");
                assertThat(refused.statusCode()).isEqualTo(409);
                assertThat(refused.body()).contains("STORED_OBJECT_CHANGED").doesNotContain("region,amount");
                assertSafeError(api, refused.body());

                String exportId = JSON.readTree(api.post(admin, base + "/exports", null).body()).get("exportId").asString();
                api.app.getBean(JobEngine.class).runAvailable();
                JsonNode export = JSON.readTree(api.get(admin, "/api/v2/workspaces/" + workspace + "/exports/" + exportId).body());
                // Storage refuses to open the link, which is an operational error rather than definite
                // evidence of changed bytes: the export job is retried, and nothing is copied.
                assertThat(export.get("state").asString()).as(export.toString()).isEqualTo("REQUESTED");
                assertThat(export.get("jobState").asString()).isIn("RETRY_PENDING", "RECOVERY_REQUIRED", "FAILED");
                try (Stream<Path> files = Files.walk(api.root.resolve("workspaces"))) {
                    assertThat(files.filter(p -> p.toString().contains("/jobs/")).filter(Files::isRegularFile)).isEmpty();
                }
            } finally {
                Files.deleteIfExists(elsewhere);
            }
        }
    }

    @Test
    void sec05_crossOriginAndUnauthenticatedWritesAreRejectedAndChangeNothing() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String request = ingest(api, admin, workspace, "orders.csv", "orders");
            String asset = assetIds(api).getFirst();
            String base = "/api/v2/workspaces/" + workspace;
            String create = JSON.writeValueAsString(Map.of("connectorId", "file-upload", "originalFilename", "x.csv"));
            String[] tables = {"ingestion_requests", "catalog_asset_versions", "pipelines_definitions", "delivery_exports",
                "platform_outbox", "execution_jobs"};
            Map<String, Long> before = counts(api, tables);

            for (String origin : List.of("http://evil.example.com", "http://localhost:5173", "null")) {
                Map<String, String> headers = Map.of("Origin", origin);
                List<HttpResponse<String>> responses = List.of(
                        api.send("POST", base + "/ingestion-requests", create, admin, true, headers),
                        api.send("POST", base + "/ingestion-requests/" + request + "/submit", null, admin, true, headers),
                        api.send("POST", base + "/assets/" + asset + "/versions/1/exports", null, admin, true, headers),
                        api.send("DELETE", base + "/assets/" + asset + "/versions/1", null, admin, true, headers),
                        api.send("POST", base + "/pipelines", "{}", admin, true, headers),
                        api.send("POST", "/api/v2/session", V2Api.json(Map.of("username", V2Api.ADMIN,
                                "password", V2Api.ADMIN_PASSWORD)), null, false, headers));
                for (HttpResponse<String> response : responses) {
                    assertThat(response.statusCode()).as(origin + " " + response.uri()).isEqualTo(403);
                    assertThat(response.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
                    assertSafeError(api, response.body());
                }
            }
            // Without a session a workspace resource answers 401; with a session but no CSRF token a write is refused.
            assertThat(api.send("GET", base + "/assets", null, null, false).statusCode()).isEqualTo(401);
            assertThat(api.send("POST", base + "/ingestion-requests", create, null, false).statusCode()).isEqualTo(401);
            assertThat(api.send("POST", base + "/ingestion-requests", create, admin, false).statusCode()).isEqualTo(403);
            assertThat(counts(api, tables)).isEqualTo(before);
        }
    }

    @Test
    void sec06_errorResponsesCarryOnlyAStableCodeAndASafeMessage() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String base = "/api/v2/workspaces/" + workspace;
            List<HttpResponse<String>> responses = new ArrayList<>(List.of(
                    api.post(admin, base + "/ingestion-requests", "{\"connectorId\":"),
                    api.post(admin, base + "/ingestion-requests", "{\"connectorId\":\"file-upload\",\"declaredSizeBytes\":-1}"),
                    api.post(admin, base + "/pipelines", "{\"format\":\"YAML\",\"definition\":\"nodes: [\"}"),
                    api.get(admin, base + "/assets/00000000-0000-0000-0000-000000000000"),
                    api.get(admin, "/api/v2/no-such-endpoint"),
                    api.send("PATCH", "/api/v2/version", null, admin, true),
                    api.get(admin, "/api/v2/workspaces/00000000-0000-0000-0000-000000000000/assets")));
            for (HttpResponse<String> response : responses) {
                assertThat(response.statusCode()).as(response.uri().toString()).isBetween(400, 499);
                assertThat(response.body()).as(response.uri().toString()).contains("\"code\":\"");
                assertSafeError(api, response.body());
            }
        }
    }

    @Test
    void sec07_logsNeverContainDataValuesOrTheDatabasePassword(CapturedOutput output) throws Exception {
        String marker = "SECRETMARKER7f3a";
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String base = "/api/v2/workspaces/" + workspace;
            byte[] valid = ("region,amount\n" + marker + "-north,10\nsouth," + marker + "\n").getBytes(StandardCharsets.UTF_8);
            byte[] invalid = ("region,amount\n" + marker + ",1,extra\n").getBytes(StandardCharsets.UTF_8);
            String good = IngestionApiTest.ingest(api, admin, workspace,
                    Map.of("originalFilename", "valid.csv", "targetAssetName", "valid"), valid);
            String bad = IngestionApiTest.ingest(api, admin, workspace,
                    Map.of("originalFilename", "invalid.csv", "targetAssetName", "invalid"), invalid);
            assertThat(api.get(admin, ingestion(workspace) + "/" + good).body()).contains("\"disposition\":\"REGISTERED\"");
            assertThat(api.get(admin, ingestion(workspace) + "/" + bad).body()).contains("\"disposition\":\"QUARANTINED\"");
            String asset = api.jdbc().sql("SELECT asset_id::text FROM catalog_assets WHERE name = 'valid'")
                    .query(String.class).single();

            // A pipeline whose blocking quality check fails on the marked values, and an export and download.
            String pipeline = PipelineRunTest.create(api, admin, workspace, """
                    schemaVersion: 1
                    name: leak-check
                    inputs:
                      source: { asset: valid }
                    outputs:
                      result: { asset: leak-result, format: csv }
                    nodes:
                      - id: pick
                        type: sql
                        inputs: [source]
                        query: SELECT region, amount FROM source WHERE region <> $skip
                      - id: check
                        type: quality
                        inputs: [pick]
                        rules:
                          - rule: allowedValues
                            column: region
                            values: [north, south]
                      - id: save
                        type: write
                        inputs: [pick]
                        dependsOn: [check]
                        output: result
                    parameters:
                      skip: { type: string, default: none }
                    """);
            PipelineRunTest.startRun(api, admin, workspace, pipeline, Map.of("skip", marker + "-param"));
            api.app.getBean(JobEngine.class).runAvailable();
            String export = JSON.readTree(api.post(admin, base + "/assets/" + asset + "/versions/1/exports", null).body())
                    .get("exportId").asString();
            api.app.getBean(JobEngine.class).runAvailable();
            assertThat(bytes(api, admin, base + "/exports/" + export + "/content").body()).isEqualTo(valid);
            assertThat(bytes(api, admin, base + "/assets/" + asset + "/versions/1/content").body()).isEqualTo(valid);
            api.get(admin, base + "/jobs");
            api.get(admin, base + "/audit");

            // An internal failure that logs a stack trace: the stored bytes changed behind the version.
            Path stored = api.root.resolve(api.jdbc().sql(
                    "SELECT storage_object_key FROM catalog_asset_versions WHERE asset_id = ?::uuid")
                    .param(asset).query(String.class).single());
            Files.writeString(stored, "region,amount\n" + marker + "-changed,1\n");
            assertThat(api.get(admin, base + "/assets/" + asset + "/versions/1/content").statusCode()).isEqualTo(409);
        }
        String password = System.getenv("DATAORBIT_DB_PASSWORD");
        assertThat(output.getAll()).doesNotContain(marker);
        if (password != null && password.length() >= 8) {
            assertThat(output.getAll()).doesNotContain(password);
        }
    }

    // ---- helpers ----

    private static String ingest(V2Api api, Client admin, String workspace, String filename, String assetName)
            throws Exception {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("connectorId", "file-upload");
        fields.put("originalFilename", filename);
        fields.put("targetAssetName", assetName);
        fields.put("formatId", "csv");
        HttpResponse<String> created = api.post(admin, ingestion(workspace), JSON.writeValueAsString(fields));
        assertThat(created.statusCode()).as(filename + ": " + created.body()).isEqualTo(201);
        String request = V2Api.field(created.body(), "requestId");
        assertThat(api.sendBytes(admin, "PUT", ingestion(workspace) + "/" + request + "/content", ORDERS, Map.of())
                .statusCode()).isEqualTo(200);
        assertThat(api.post(admin, ingestion(workspace) + "/" + request + "/submit", null).statusCode()).isEqualTo(202);
        api.app.getBean(JobEngine.class).runAvailable();
        return request;
    }

    private static String ingestion(String workspace) {
        return "/api/v2/workspaces/" + workspace + "/ingestion-requests";
    }

    private static List<String> assetIds(V2Api api) {
        return api.jdbc().sql("SELECT asset_id::text FROM catalog_assets ORDER BY created_at").query(String.class).list();
    }

    private static HttpResponse<byte[]> bytes(V2Api api, Client client, String path) throws Exception {
        return api.http.send(HttpRequest.newBuilder(URI.create(api.base + path))
                .header("Cookie", "DATAORBIT_SESSION=" + client.token()).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
    }

    private static long count(V2Api api, String sql) {
        return api.jdbc().sql(sql).query(Long.class).single();
    }

    private static Map<String, Long> counts(V2Api api, String... tables) {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String table : tables) {
            counts.put(table, count(api, "SELECT count(*) FROM " + table));
        }
        return counts;
    }

    private static List<String> listing(Path directory) throws Exception {
        try (Stream<Path> entries = Files.list(directory)) {
            return entries.map(path -> path.getFileName().toString()).sorted().toList();
        }
    }

    private static void deleteTree(Path directory) throws Exception {
        try (Stream<Path> entries = Files.walk(directory)) {
            for (Path path : entries.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    /** No local path, stack trace, exception name, SQL, connection detail or server banner in a public body. */
    private static void assertSafeError(V2Api api, String body) {
        assertThat(body).doesNotContain(api.root.toString(), System.getProperty("user.home") + "/", "Exception",
                "\tat ", "at io.github", "SELECT ", "INSERT ", "jdbc:", "postgresql", "Apache Tomcat", "Whitelabel",
                V2Api.ADMIN_PASSWORD);
    }
}
