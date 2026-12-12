package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.status.UploadCommands;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Security and log-hygiene review (handbook chapter 17, issue #70), end to end over real
 * HTTP on a temporary schema and storage root. Each test is one claim of
 * {@code docs/testing/security-review.md}.
 */
@ExtendWith(OutputCaptureExtension.class)
class SecurityEndToEndTest {

    /** A marker that appears only inside uploaded CSV cells; it must never reach a log line. */
    private static final String CELL_MARKER = "Cell-Marker-5f1e9c";
    private static final byte[] VALID =
            ("id,name,secret\n1,Ada," + CELL_MARKER + "\n2,Grace," + CELL_MARKER + "-2\n").getBytes(StandardCharsets.UTF_8);
    private static final byte[] INVALID =
            ("id,name,secret\n1,Ada,\"" + CELL_MARKER + "\"x\n2,Grace\n").getBytes(StandardCharsets.UTF_8);
    private static final String EVIL_ORIGIN = "http://evil.example.com";

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void sec01_aTraversalOrAbsoluteFilenameNeverBecomesAPath() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            Path outside = api.root.getParent();
            List<String> before = listing(outside);
            for (String name : List.of("../../escape.csv", "/etc/passwd", "..\\..\\escape.csv", "a/../../b.csv",
                    "C:\\Windows\\x.csv", "..", "%2e%2e%2fescape.csv", "name\u202Egnp.csv")) {
                HttpResponse<String> created = api.initialize("{\"originalFilename\":\"" + name.replace("\\", "\\\\")
                        + "\",\"declaredSizeBytes\":" + VALID.length + "}");
                assertThat(created.statusCode()).as(name).isEqualTo(201);
                UUID id = UploadApi.datasetId(created.body());
                assertThat(api.put(id, VALID).statusCode()).as(name).isEqualTo(200);
                assertThat(api.execute(id.toString()).body()).as(name).contains("\"state\":\"COMPLETED\"");

                String key = api.app.getBean(UploadCommands.class).find(id).orElseThrow().staged().location().objectKey();
                assertThat(key).as(name).startsWith("staging/" + id + "/").doesNotContain("..").doesNotContain("\\");

                HttpResponse<byte[]> download = api.getBytes("/api/v1/datasets/" + id + "/download");
                assertThat(download.statusCode()).as(name).isEqualTo(200);
                assertThat(download.body()).isEqualTo(VALID);
                String disposition = download.headers().firstValue("Content-Disposition").orElseThrow();
                assertThat(disposition).as(name).startsWith("attachment;").doesNotContain("\r", "\n", "/", "\\", "\u202E");
            }
            // A filename with control characters (a forged header or log line) is refused outright.
            for (String name : List.of("evil\r\nX-Injected: 1.csv", "tab\tname.csv", "nul\u0000.csv")) {
                String json = "{\"originalFilename\":\"" + name.replace("\r", "\\r").replace("\n", "\\n")
                        .replace("\t", "\\t").replace("\u0000", "\\u0000") + "\",\"declaredSizeBytes\":10}";
                HttpResponse<String> refused = api.initialize(json);
                assertThat(refused.statusCode()).as(json).isEqualTo(400);
                assertThat(refused.body()).contains("\"code\":\"INVALID_REQUEST\"");
            }
            assertThat(everyFileIsBeneath(api.root)).isTrue();
            assertThat(listing(outside)).as("nothing written beside the storage root").isEqualTo(before);
        }
    }

    @Test
    void sec02_aDatasetIdInTheUrlIsNeverUsedAsAPath() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            List<String> paths = List.of("..", "..%2F..%2Fetc%2Fpasswd", "%2e%2e", "..%5C..%5Cx", "not-a-uuid",
                    "00000000-0000-0000-0000-00000000000G", "00000000-0000-0000-0000-000000000000%00");
            for (String bad : paths) {
                for (HttpRequest request : List.of(
                        get(api, "/api/v1/datasets/" + bad + "/status"),
                        get(api, "/api/v1/datasets/" + bad + "/download"),
                        put(api, "/api/v1/uploads/" + bad + "/content", null),
                        post(api, "/api/v1/datasets/" + bad + "/execute", null))) {
                    HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
                    assertThat(response.statusCode()).as(request.method() + " " + request.uri()).isIn(400, 404);
                    assertNoLeak(api, response.body());
                }
            }
            assertThat(everyFileIsBeneath(api.root)).isTrue();
        }
    }

    @Test
    void sec03_aSymlinkedTierDirectoryIsNeverFollowed() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            Path elsewhere = Files.createTempDirectory("dataorbit-elsewhere");
            try {
                UUID id = api.staged("sales.csv", VALID);
                Path hot = api.root.resolve("hot");
                deleteIfEmptyDirectory(hot);
                Files.createSymbolicLink(hot, elsewhere);

                HttpResponse<String> execute = api.execute(id.toString());

                assertThat(execute.body()).contains("\"state\":\"FAILED\"");
                assertNoLeak(api, execute.body());
                assertThat(listing(elsewhere)).as("nothing written through the link").isEmpty();
                assertThat(Files.readAllBytes(stagedFile(api, id))).as("source preserved").isEqualTo(VALID);
            } finally {
                Files.deleteIfExists(api.root.resolve("hot"));
                deleteTree(elsewhere);
            }
        }
    }

    @Test
    void sec04_aRetainedObjectReplacedByASymlinkIsNeverServed() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            Path elsewhere = Files.createTempFile("dataorbit-elsewhere", ".csv");
            try {
                UUID id = api.staged("sales.csv", VALID);
                assertThat(api.execute(id.toString()).body()).contains("\"state\":\"COMPLETED\"");
                Path retained = api.root.resolve("hot/" + id + "/" + id + ".csv");
                Files.write(elsewhere, VALID);
                Files.delete(retained);
                Files.createSymbolicLink(retained, elsewhere);

                HttpResponse<String> download = api.get("/api/v1/datasets/" + id + "/download");

                assertThat(download.statusCode()).isNotEqualTo(200);
                assertThat(download.body()).doesNotContain(CELL_MARKER);
                assertNoLeak(api, download.body());
            } finally {
                Files.deleteIfExists(elsewhere);
            }
        }
    }

    @Test
    void sec05_crossOriginWritesAreRejectedWith403AndChangeNothing() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID staged = api.staged("sales.csv", VALID);
            UUID initialized = api.initialize("other.csv", VALID.length);
            long datasets = count(api, "datasets");
            long jobs = count(api, "processing_jobs");
            long events = count(api, "processing_events");

            for (String origin : List.of(EVIL_ORIGIN, "http://localhost:5173", "null")) {
                List<HttpRequest> writes = List.of(
                        withOrigin(post(api, "/api/v1/uploads/initialize",
                                "{\"originalFilename\":\"x.csv\",\"declaredSizeBytes\":10}"), origin),
                        withOrigin(put(api, "/api/v1/uploads/" + initialized + "/content", VALID), origin),
                        withOrigin(post(api, "/api/v1/datasets/" + staged + "/execute", null), origin),
                        withOrigin(post(api, "/api/v1/datasets/" + staged + "/retry", null), origin));
                for (HttpRequest write : writes) {
                    HttpResponse<String> response = http.send(write, HttpResponse.BodyHandlers.ofString());
                    assertThat(response.statusCode()).as(origin + " " + write.method() + " " + write.uri()).isEqualTo(403);
                    assertThat(response.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
                }
            }

            assertThat(count(api, "datasets")).isEqualTo(datasets);
            assertThat(count(api, "processing_jobs")).isEqualTo(jobs);
            assertThat(count(api, "processing_events")).isEqualTo(events);
            assertThat(api.get("/api/v1/datasets/" + initialized + "/status").body()).contains("\"uploadState\":\"INITIALIZED\"");
        }
    }

    @Test
    void sec06_errorResponsesCarryOnlyAStableCodeAndASafeMessage() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            List<HttpResponse<String>> errors = new ArrayList<>();
            errors.add(api.initialize("{not json"));
            errors.add(api.initialize("{\"originalFilename\":\"a.csv\",\"declaredSizeBytes\":-1}"));
            errors.add(api.get("/api/v1/datasets/" + UUID.randomUUID() + "/status"));
            errors.add(api.get("/api/v1/no-such-endpoint"));
            errors.add(http.send(HttpRequest.newBuilder(URI.create(base(api) + "/api/v1/version"))
                    .method("DELETE", HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString()));
            UUID invalid = api.staged("bad.csv", INVALID);
            api.execute(invalid.toString());
            errors.add(api.get("/api/v1/datasets/" + invalid + "/download"));

            // An internal failure: the staging area is a file, so staging cannot create its directory.
            UUID failing = api.initialize("sales.csv", VALID.length);
            Path staging = api.root.resolve("staging");
            deleteTree(staging);
            Files.writeString(staging, "not a directory");
            HttpResponse<String> failed = api.put(failing, VALID);
            assertThat(failed.statusCode()).isEqualTo(500);
            errors.add(failed);

            for (HttpResponse<String> error : errors) {
                assertThat(error.statusCode()).as(error.uri().toString()).isGreaterThanOrEqualTo(400);
                assertNoLeak(api, error.body());
            }
            // Staging could not even be inspected, so the bytes' fate is uncertain: recovery, not "nothing stored".
            assertThat(failed.body()).contains("\"code\":\"UPLOAD_RECOVERY_REQUIRED\"");
        }
    }

    @Test
    void sec07_logsNeverContainCsvContentOrTheDatabasePassword(CapturedOutput output) throws Exception {
        Path root;
        try (UploadApi api = UploadApi.start()) {
            root = api.root;
            UUID valid = api.staged("sales.csv", VALID);
            api.execute(valid.toString());
            api.getBytes("/api/v1/datasets/" + valid + "/download");
            UUID invalid = api.staged("bad.csv", INVALID);
            api.execute(invalid.toString());
            assertThat(api.get("/api/v1/datasets/" + invalid + "/jobs").body()).doesNotContain(CELL_MARKER);
            assertThat(api.get("/api/v1/datasets/" + invalid + "/events?size=100").body()).doesNotContain(CELL_MARKER);
            // An internal failure, which logs a stack trace.
            UUID failing = api.initialize("sales.csv", VALID.length);
            Path staging = api.root.resolve("staging");
            deleteTree(staging);
            Files.writeString(staging, "not a directory");
            assertThat(api.put(failing, VALID).statusCode()).isEqualTo(500);
        }

        assertThat(output.getAll()).contains("Upload of dataset").doesNotContain(CELL_MARKER)
                .as("no full local path").doesNotContain(root.toString());
        String password = System.getenv("DATAORBIT_DB_PASSWORD");
        if (password != null && password.length() >= 4) {
            assertThat(output.getAll()).doesNotContain(password);
        }
    }

    /** Every log line written while a request is handled carries that request's correlation ID (#96). */
    @Test
    void logLinesOfARequestCarryItsCorrelationId(CapturedOutput output) throws Exception {
        String correlationId = UUID.randomUUID().toString();
        try (UploadApi api = UploadApi.start(
                "logging.level.io.github.rakshitsharma0402.dataorbit.web.infrastructure.CorrelationIdFilter=DEBUG")) {
            UUID id = api.initialize("sales.csv", VALID.length);
            // An internal failure during the upload, which the error handler logs with its stack trace.
            Path staging = api.root.resolve("staging");
            deleteTree(staging);
            Files.writeString(staging, "not a directory");
            HttpResponse<String> response = http.send(HttpRequest.newBuilder(
                            URI.create(base(api) + "/api/v1/uploads/" + id + "/content"))
                    .header("Content-Type", "text/csv")
                    .header("X-Correlation-Id", correlationId)
                    .PUT(HttpRequest.BodyPublishers.ofByteArray(VALID)).build(), HttpResponse.BodyHandlers.ofString());

            assertThat(response.statusCode()).isEqualTo(500);
            assertThat(response.headers().firstValue("X-Correlation-Id")).contains(correlationId);
        }
        List<String> requestLines = output.getAll().lines()
                .filter(line -> line.contains("Upload of dataset") || line.contains("PUT /api/v1/uploads/"))
                .toList();
        assertThat(requestLines).hasSize(2).allSatisfy(line -> assertThat(line).contains("[" + correlationId + "]"));
    }

    // --- helpers -------------------------------------------------------------------------------

    /** No local path, stack trace, SQL, connection string, secret or server banner in a public body. */
    private static void assertNoLeak(UploadApi api, String body) {
        assertThat(body).doesNotContain(api.root.toString(), api.root.getParent().toString(), System.getProperty("user.home"))
                .doesNotContain("Exception", "\tat ", "at io.github", "at java.", "at org.")
                .doesNotContain("SELECT ", "INSERT ", "UPDATE ", "jdbc:", "postgresql")
                .doesNotContain("Tomcat", "Whitelabel", "\"trace\"")
                .doesNotContain(CELL_MARKER);
        String password = System.getenv("DATAORBIT_DB_PASSWORD");
        if (password != null && password.length() >= 4) {
            assertThat(body).doesNotContain(password);
        }
    }

    private static String base(UploadApi api) {
        return "http://127.0.0.1:" + api.port();
    }

    private static HttpRequest get(UploadApi api, String path) {
        return HttpRequest.newBuilder(URI.create(base(api) + path)).GET().build();
    }

    private static HttpRequest post(UploadApi api, String path, String json) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base(api) + path));
        if (json == null) {
            return builder.POST(HttpRequest.BodyPublishers.noBody()).build();
        }
        return builder.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json)).build();
    }

    private static HttpRequest put(UploadApi api, String path, byte[] csv) {
        return HttpRequest.newBuilder(URI.create(base(api) + path))
                .header("Content-Type", "text/csv")
                .PUT(HttpRequest.BodyPublishers.ofByteArray(csv == null ? VALID : csv))
                .build();
    }

    private static HttpRequest withOrigin(HttpRequest request, String origin) {
        return HttpRequest.newBuilder(request, (name, value) -> true).header("Origin", origin).build();
    }

    private static long count(UploadApi api, String table) {
        return api.app.getBean(JdbcClient.class).sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }

    private static Path stagedFile(UploadApi api, UUID id) {
        return api.root.resolve(api.app.getBean(UploadCommands.class).find(id).orElseThrow().staged().location().objectKey());
    }

    private static boolean everyFileIsBeneath(Path root) throws IOException {
        Path real = root.toRealPath();
        try (Stream<Path> files = Files.walk(real)) {
            for (Path file : files.toList()) {
                if (Files.isSymbolicLink(file) || !file.toRealPath().startsWith(real)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static List<String> listing(Path dir) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.map(path -> path.getFileName().toString()).sorted().toList();
        }
    }

    private static void deleteIfEmptyDirectory(Path dir) throws IOException {
        if (Files.isDirectory(dir)) {
            Files.delete(dir);
        }
    }

    private static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> files = Files.walk(dir)) {
            for (Path path : files.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
