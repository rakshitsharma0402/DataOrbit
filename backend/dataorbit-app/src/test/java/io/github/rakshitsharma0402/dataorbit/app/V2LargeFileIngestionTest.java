package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import io.github.rakshitsharma0402.dataorbit.app.LargeFileEndToEndTest.GeneratedCsv;
import io.github.rakshitsharma0402.dataorbit.execution.application.JobEngine;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The v2 large-file run (#112, specification 08 sections 4.2, 4.3 and 5): a maximum-size
 * (250,000,000 byte) valid CSV through the v2 ingestion path twice, first into a new asset without
 * quality rules, then into the same asset with ten rules, with profiling both times, and the second
 * version downloaded and hashed. The application and this test share one JVM capped at 256 MiB of
 * heap; the file is generated as it is sent and hashed as it is received, so no copy is held here.
 *
 * <p>Opt-in through the {@code large-file} Maven profile. Ingestion time is measured from submit to
 * {@code SUCCEEDED} with the job run by {@code JobEngine.runAvailable()}; peak heap, GC and timings are
 * written to {@code dataorbit-app/target/v2-large-file-report.txt} and compared with the budgets there.
 */
@Tag("large-file-v2")
class V2LargeFileIngestionTest {

    private static final long MAX_UPLOAD_BYTES = 250_000_000L;
    private static final long HEAP_CAP = 256L * 1024 * 1024;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @BeforeAll
    static void theHeapIsReallyCapped() {
        assertThat(Runtime.getRuntime().maxMemory()).as("run with -Xmx256m").isLessThanOrEqualTo(HEAP_CAP);
    }

    @Test
    void a250MbCsvIsIngestedWithAndWithoutRulesAndDownloadedWithExactBytesUnderA256MibHeap() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            V2Api.Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String base = "/api/v2/workspaces/" + workspace;
            HttpClient http = HttpClient.newHttpClient();
            resetPeaks();

            Run first = ingest(api, http, admin, base, Map.of("originalFilename", "large.csv", "targetAssetName", "Large"));
            String asset = first.assetId();
            HttpResponse<String> rules = api.send("PUT", base + "/assets/" + asset + "/quality-rules",
                    JSON.writeValueAsString(Map.of("rules", tenRules())), admin, true);
            assertThat(rules.statusCode()).as(rules.body()).isEqualTo(200);
            Map<String, Object> next = new LinkedHashMap<>();
            next.put("originalFilename", "large-2.csv");
            next.put("targetAssetId", asset);
            Run second = ingest(api, http, admin, base, next);

            JsonNode report = JSON.readTree(api.get(admin, base + "/assets/" + asset + "/versions/2/quality-reports").body())
                    .get("items").get(0);
            assertThat(report.get("results")).hasSize(10);
            JsonNode profile = JSON.readTree(api.get(admin, base + "/assets/" + asset + "/versions/2/profile").body());
            long rows = profile.get("rowCount").asLong();
            assertThat(rows).isPositive();

            long downloadStarted = System.nanoTime();
            HttpResponse<InputStream> download = http.send(HttpRequest.newBuilder(
                            URI.create(api.base + base + "/assets/" + asset + "/versions/2/content"))
                    .header("Cookie", "DATAORBIT_SESSION=" + admin.token()).GET().build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            assertThat(download.statusCode()).isEqualTo(200);
            MessageDigest received = MessageDigest.getInstance("SHA-256");
            long receivedBytes = 0;
            try (InputStream body = download.body()) {
                byte[] buffer = new byte[64 * 1024];
                for (int n; (n = body.read(buffer)) != -1; ) {
                    received.update(buffer, 0, n);
                    receivedBytes += n;
                }
            }
            double downloadSeconds = seconds(System.nanoTime() - downloadStarted);
            assertThat(receivedBytes).isEqualTo(MAX_UPLOAD_BYTES);
            assertThat(HexFormat.of().formatHex(received.digest())).isEqualTo(second.sha256());

            report(first, second, rows, report, downloadSeconds);
        }
    }

    /** One ingestion: create, stream the generated file, submit, run the job; timings per phase. */
    private static Run ingest(V2Api api, HttpClient http, V2Api.Client admin, String base, Map<String, Object> fields)
            throws Exception {
        Map<String, Object> all = new LinkedHashMap<>(fields);
        all.put("connectorId", "file-upload");
        all.put("declaredSizeBytes", MAX_UPLOAD_BYTES);
        all.put("formatId", "csv");
        all.put("formatOptions", Map.of("delimiter", ",", "comments", "none"));
        HttpResponse<String> created = api.post(admin, base + "/ingestion-requests", JSON.writeValueAsString(all));
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        String request = V2Api.field(created.body(), "requestId");

        long started = System.nanoTime();
        GeneratedCsv file = new GeneratedCsv(MAX_UPLOAD_BYTES);
        HttpResponse<String> put = http.send(HttpRequest.newBuilder(
                        URI.create(api.base + base + "/ingestion-requests/" + request + "/content"))
                .header("Content-Type", "application/octet-stream")
                .header("Cookie", "DATAORBIT_SESSION=" + admin.token())
                .header("X-CSRF-Token", admin.csrf())
                .PUT(HttpRequest.BodyPublishers.fromPublisher(HttpRequest.BodyPublishers.ofInputStream(() -> file),
                        MAX_UPLOAD_BYTES))
                .timeout(Duration.ofMinutes(10))
                .build(), HttpResponse.BodyHandlers.ofString());
        long uploaded = System.nanoTime();
        String sha256 = file.sha256();
        assertThat(put.statusCode()).as(put.body()).isEqualTo(200);
        assertThat(put.body()).contains("\"sizeBytes\":" + MAX_UPLOAD_BYTES, "\"sha256\":\"" + sha256 + "\"");

        HttpResponse<String> submitted = api.post(admin, base + "/ingestion-requests/" + request + "/submit", null);
        assertThat(submitted.statusCode()).as(submitted.body()).isEqualTo(202);
        api.app.getBean(JobEngine.class).runAvailable();
        long finished = System.nanoTime();
        String job = V2Api.field(submitted.body(), "jobId");
        assertThat(api.get(admin, base + "/jobs/" + job).body()).contains("\"state\":\"SUCCEEDED\"");
        String body = api.get(admin, base + "/ingestion-requests/" + request).body();
        assertThat(body).contains("\"disposition\":\"REGISTERED\"");
        return new Run(V2Api.field(body, "assetId"), sha256, seconds(uploaded - started), seconds(finished - uploaded),
                steps(api, job));
    }

    /** The time between the job's recorded events, by the event (and step) that started each span. */
    private static String steps(V2Api api, String job) {
        List<String> lines = api.jdbc().sql("""
                SELECT event_type || COALESCE(' ' || (payload ->> 'step'), '') || ': '
                       || to_char(EXTRACT(EPOCH FROM (lead(occurred_at) OVER (ORDER BY event_sequence) - occurred_at)), 'FM990.00')
                       || ' s'
                FROM execution_job_events WHERE job_id = ?::uuid ORDER BY event_sequence
                """).param(job).query(String.class).list();
        return String.join("", lines.stream().filter(line -> line != null).map(line -> "\n    " + line).toList());
    }

    private record Run(String assetId, String sha256, double uploadSeconds, double ingestSeconds, String steps) {
    }

    private static List<Map<String, Object>> tenRules() {
        return List.of(
                Map.of("type", "NOT_NULL", "column", "id"),
                Map.of("type", "NOT_NULL", "column", "name"),
                Map.of("type", "NOT_NULL", "column", "amount"),
                Map.of("type", "UNIQUE", "column", "id", "severity", "WARNING"),
                Map.of("type", "RANGE", "column", "amount", "min", 0, "max", 1000),
                Map.of("type", "RANGE", "column", "id", "min", 0),
                Map.of("type", "PATTERN", "column", "id", "pattern", "[0-9]+"),
                Map.of("type", "PATTERN", "column", "name", "pattern", "[a-z ]+"),
                Map.of("type", "ALLOWED_VALUES", "column", "name", "values", List.of("some name")),
                Map.of("type", "ROW_COUNT", "min", 1));
    }

    private static void resetPeaks() {
        System.gc();
        heapPools().forEach(MemoryPoolMXBean::resetPeakUsage);
    }

    private static List<MemoryPoolMXBean> heapPools() {
        return ManagementFactory.getMemoryPoolMXBeans().stream().filter(p -> p.getType() == MemoryType.HEAP).toList();
    }

    private static void report(Run first, Run second, long rows, JsonNode qualityReport, double downloadSeconds)
            throws IOException {
        long peak = heapPools().stream().mapToLong(p -> p.getPeakUsage().getUsed()).sum();
        long collections = 0;
        long collectionMillis = 0;
        for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            collections += Math.max(0, gc.getCollectionCount());
            collectionMillis += Math.max(0, gc.getCollectionTime());
        }
        StringBuilder statuses = new StringBuilder();
        qualityReport.get("results").forEach(result -> statuses.append(String.format(Locale.ROOT, "%n  %s %s: %s",
                result.get("rule").get("type").asString(),
                result.get("rule").path("column").isString() ? result.get("rule").get("column").asString() : "-",
                result.get("status").asString())));
        String text = String.format(Locale.ROOT, """
                DataOrbit v2 large-file run (V2LargeFileIngestionTest)
                file: %,d bytes, generated valid CSV, %,d rows; version 2 SHA-256 %s
                heap cap (-Xmx): %.1f MiB, shared by the application and the test client
                peak heap used (sum of heap pool peaks, an upper bound): %.1f MiB   [budget: <= 160 MiB]
                GC since JVM start: %d collections, %d ms
                run 1, new asset, no rules (profiling only):
                  upload (PUT, stream and stage): %.2f s
                  submit to SUCCEEDED: %.2f s   [budget: <= 3.0 s]
                  job events, time to the next event:%s
                run 2, same asset, 10 rules and profiling:
                  upload (PUT, stream and stage): %.2f s
                  submit to SUCCEEDED: %.2f s   [budget: <= 6.0 s]
                  job events, time to the next event:%s
                  quality outcome: %s%s
                download of version 2 (stream and hash): %.2f s   [budget: <= 0.5 s]
                java: %s, %s %s, %d processors
                """,
                MAX_UPLOAD_BYTES, rows, second.sha256(), mib(Runtime.getRuntime().maxMemory()), mib(peak),
                collections, collectionMillis, first.uploadSeconds(), first.ingestSeconds(), first.steps(),
                second.uploadSeconds(), second.ingestSeconds(), second.steps(), qualityReport.get("outcome").asString(), statuses, downloadSeconds,
                Runtime.version(), System.getProperty("os.name"), System.getProperty("os.arch"),
                Runtime.getRuntime().availableProcessors());
        System.out.println(text);
        Path target = Path.of("target");
        if (Files.isDirectory(target)) {
            Files.writeString(target.resolve("v2-large-file-report.txt"), text, StandardCharsets.UTF_8);
        }
    }

    private static double mib(long bytes) {
        return bytes / (1024.0 * 1024.0);
    }

    private static double seconds(long nanos) {
        return nanos / 1_000_000_000.0;
    }
}
