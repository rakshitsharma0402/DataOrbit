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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import io.github.rakshitsharma0402.dataorbit.execution.application.JobEngine;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Milestone 3 acceptance (#112): files in the four formats are ingested end to end through
 * {@code /api/v2} with quality reports and profiles; injected failures end in the states
 * specification 04 names, with bytes kept; and the small-file ingestion budgets of specification 08
 * are measured. The 250 MB budgets are measured by {@code V2LargeFileIngestionTest} in the
 * {@code large-file} profile. Timings are written to {@code target/ingestion-budget-report.txt}.
 */
class M3AcceptanceTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Path REPORT = Path.of("target", "ingestion-budget-report.txt");
    private static V2Api api;
    private static V2Api.Client admin;
    private static String workspace;

    @BeforeAll
    static void start() throws Exception {
        api = V2Api.start("dataorbit.jobs.enabled=false");
        admin = api.admin();
        workspace = api.defaultWorkspace();
    }

    @AfterAll
    static void stop() throws Exception {
        api.close();
    }

    @Test
    void filesInEveryFormatAreIngestedWithQualityReportsAndProfiles() throws Exception {
        record Case(String filename, Map<String, Object> options, byte[] first, byte[] second, Map<String, Object> rule,
                String expected) {
        }
        List<Case> cases = List.of(
                new Case("orders.csv", Map.of("delimiter", "|", "comments", "hash"),
                        bytes("# shop export\nid|total\n1|9.5\n2|3\n"), bytes("# shop export\nid|total\n3|4\n3|-1\n"),
                        Map.of("type", "UNIQUE", "column", "id"), "FAILED"),
                new Case("customers.json", Map.of(), bytes("[{\"id\":1,\"name\":\"Ada\"}]"),
                        bytes("[{\"id\":2,\"name\":\"Grace\"},{\"id\":3,\"name\":\"Edsger\"}]"),
                        Map.of("type", "NOT_NULL", "column", "name"), "PASSED"),
                new Case("events.jsonl", Map.of(), bytes("{\"page\":\"/\"}\n"), bytes("{\"page\":\"/a\"}\n{\"page\":\"\"}\n"),
                        Map.of("type", "NOT_NULL", "column", "page"), "FAILED"),
                new Case("metrics.parquet", Map.of(), parquet(10), parquet(30),
                        Map.of("type", "ROW_COUNT", "min", 20), "PASSED"));

        for (Case c : cases) {
            Map<String, Object> first = new LinkedHashMap<>();
            first.put("originalFilename", c.filename());
            if (!c.options().isEmpty()) {
                first.put("formatOptions", c.options());
            }
            String request = ingest(first, c.first());
            JsonNode created = request(request);
            assertThat(created.get("disposition").asString()).as(c.filename()).isEqualTo("REGISTERED");
            String asset = created.get("assetId").asString();
            HttpResponse<String> rules = api.send("PUT", assets() + "/" + asset + "/quality-rules",
                    JSON.writeValueAsString(Map.of("rules", List.of(c.rule()))), admin, true);
            assertThat(rules.statusCode()).as(rules.body()).isEqualTo(200);

            Map<String, Object> second = new LinkedHashMap<>(first);
            second.put("targetAssetId", asset);
            JsonNode next = request(ingest(second, c.second()));
            assertThat(next.get("disposition").asString()).as(c.filename()).isEqualTo("REGISTERED");
            assertThat(next.get("jobState").asString()).isEqualTo("SUCCEEDED");

            JsonNode reports = JSON.readTree(api.get(admin, assets() + "/" + asset + "/versions/2/quality-reports").body());
            assertThat(reports.get("items").get(0).get("outcome").asString()).as(c.filename()).isEqualTo(c.expected());
            assertThat(reports.get("items").get(0).get("ruleSetRevision").asInt()).isEqualTo(1);
            JsonNode profile = JSON.readTree(api.get(admin, assets() + "/" + asset + "/versions/2/profile").body());
            assertThat(profile.get("rowCount").asLong()).as(c.filename()).isPositive();
            assertThat(api.get(admin, assets() + "/" + asset + "/versions/2/schema").statusCode()).isEqualTo(200);
        }
        long edges = api.jdbc().sql("SELECT count(*) FROM lineage_edges WHERE relation = 'INGESTED_FROM'")
                .query(Long.class).single();
        assertThat(edges).isGreaterThanOrEqualTo(8);
    }

    @Test
    void injectedFailuresEndInTheSpecifiedStatesWithBytesKept() throws Exception {
        // 1. Invalid content is not an operational failure: the job succeeds and the file is quarantined.
        JsonNode invalid = request(ingest(Map.of("originalFilename", "broken.csv"), bytes("a,b\n1,2,3\n")));
        assertThat(invalid.get("jobState").asString()).isEqualTo("SUCCEEDED");
        assertThat(invalid.get("disposition").asString()).isEqualTo("QUARANTINED");
        assertThat(invalid.get("issues")).isNotEmpty();
        assertThat(invalid.get("quarantineExpiresAt").isNull()).isFalse();

        // 2. Staged bytes change behind the job: the verified copy fails, the job needs review, nothing is removed.
        String request = create("changed.csv");
        assertThat(api.sendBytes(admin, "PUT", requests() + "/" + request + "/content", bytes("a,b\n1,2\n"), Map.of())
                .statusCode()).isEqualTo(200);
        String job = V2Api.field(api.post(admin, requests() + "/" + request + "/submit", null).body(), "jobId");
        Path staged = api.root.resolve(api.jdbc().sql("SELECT staged_object_key FROM ingestion_requests WHERE request_id = ?::uuid")
                .param(request).query(String.class).single());
        Files.write(staged, bytes("a,b\n9,9\n"));
        api.app.getBean(JobEngine.class).runAvailable();
        assertThat(request(request).get("jobState").asString()).isEqualTo("RECOVERY_REQUIRED");
        assertThat(Files.exists(staged)).isTrue();
        HttpResponse<String> closed = api.post(admin, workspacePath() + "/jobs/" + job + "/review", "{\"action\":\"CLOSE\"}");
        assertThat(closed.statusCode()).as(closed.body()).isEqualTo(200);
        assertThat(closed.body()).contains("\"state\":\"FAILED\"");
        assertThat(Files.exists(staged)).as("closing keeps the bytes").isTrue();

        // 3. A cancel before the job runs wins; the staged upload stays and can be submitted again.
        String cancelled = create("cancelled.csv");
        api.sendBytes(admin, "PUT", requests() + "/" + cancelled + "/content", bytes("a\n1\n"), Map.of());
        String cancelledJob = V2Api.field(api.post(admin, requests() + "/" + cancelled + "/submit", null).body(), "jobId");
        assertThat(api.post(admin, workspacePath() + "/jobs/" + cancelledJob + "/cancel", null).statusCode()).isEqualTo(200);
        api.app.getBean(JobEngine.class).runAvailable();
        assertThat(request(cancelled).get("jobState").asString()).isEqualTo("CANCELLED");
        assertThat(request(cancelled).get("uploadState").asString()).isEqualTo("STAGED");
        assertThat(api.post(admin, requests() + "/" + cancelled + "/submit", null).statusCode()).isEqualTo(202);
        api.app.getBean(JobEngine.class).runAvailable();
        assertThat(request(cancelled).get("disposition").asString()).isEqualTo("REGISTERED");

        // 4. A wrong client checksum is refused and leaves nothing staged.
        String mismatch = create("mismatch.csv");
        HttpResponse<String> refused = api.sendBytes(admin, "PUT", requests() + "/" + mismatch + "/content", bytes("a\n1\n"),
                Map.of("X-Content-SHA256", "0".repeat(64)));
        assertThat(refused.statusCode()).isEqualTo(422);
        assertThat(refused.body()).contains("CONTENT_CHECKSUM_MISMATCH");
        assertThat(request(mismatch).get("uploadState").asString()).isEqualTo("INITIALIZED");
    }

    @Test
    void smallFileIngestionBudgetsAreMeasured() throws Exception {
        byte[] small = smallCsv();
        for (int i = 0; i < 20; i++) {
            ingest(Map.of("originalFilename", "warm-" + i + ".csv"), small); // warm up
        }
        int count = 200;
        List<Double> endToEnd = new ArrayList<>();
        List<Double> creates = new ArrayList<>();
        List<Double> submits = new ArrayList<>();
        String last = null;
        long startedAll = System.nanoTime();
        for (int i = 0; i < count; i++) {
            long started = System.nanoTime();
            Map<String, Object> fields = Map.of("connectorId", "file-upload", "originalFilename", "small-" + i + ".csv");
            HttpResponse<String> created = api.post(admin, requests(), V2Api.json(fields));
            long afterCreate = System.nanoTime();
            last = V2Api.field(created.body(), "requestId");
            assertThat(api.sendBytes(admin, "PUT", requests() + "/" + last + "/content", small, Map.of()).statusCode()).isEqualTo(200);
            long beforeSubmit = System.nanoTime();
            HttpResponse<String> submitted = api.post(admin, requests() + "/" + last + "/submit", null);
            long afterSubmit = System.nanoTime();
            api.app.getBean(JobEngine.class).runAvailable();
            String state = V2Api.field(api.get(admin, workspacePath() + "/jobs/" + V2Api.field(submitted.body(), "jobId")).body(), "state");
            long finished = System.nanoTime();
            assertThat(state).isEqualTo("SUCCEEDED");
            endToEnd.add(millis(finished - started));
            creates.add(millis(afterCreate - started));
            submits.add(millis(afterSubmit - beforeSubmit));
        }
        double totalSeconds = (System.nanoTime() - startedAll) / 1e9;

        List<Double> reads = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            long started = System.nanoTime();
            assertThat(api.get(admin, requests() + "/" + last).statusCode()).isEqualTo(200);
            reads.add(millis(System.nanoTime() - started));
        }

        byte[] invalid = invalidCsv(10_000_000);
        String quarantined = create("invalid-10mb.csv");
        api.sendBytes(admin, "PUT", requests() + "/" + quarantined + "/content", invalid, Map.of());
        long submitted = System.nanoTime();
        api.post(admin, requests() + "/" + quarantined + "/submit", null);
        api.app.getBean(JobEngine.class).runAvailable();
        double quarantineSeconds = (System.nanoTime() - submitted) / 1e9;
        assertThat(request(quarantined).get("disposition").asString()).isEqualTo("QUARANTINED");

        String text = String.format(Locale.ROOT, """
                DataOrbit M3 ingestion budgets (M3AcceptanceTest); jobs run by JobEngine.runAvailable()
                small file (%d bytes), %d sequential ingests through /api/v2 until SUCCEEDED:
                  median %.1f ms, p95 %.1f ms   [budget: p95 <= 100 ms]
                  %.1f ingests per second       [budget: >= 15]
                create request (write-only): p95 %.1f ms   [budget: p95 <= 50 ms]
                submit (write-only): p95 %.1f ms   [budget: p95 <= 50 ms]
                GET ingestion request, warm: p95 %.1f ms, p99 %.1f ms   [budget: p95 <= 15 ms, p99 <= 50 ms]
                invalid 10 MB CSV, submit to quarantined: %.3f s   [budget: <= 0.25 s]
                java: %s, %s %s, %d processors
                """, small.length, count, percentile(endToEnd, 50), percentile(endToEnd, 95), count / totalSeconds,
                percentile(creates, 95), percentile(submits, 95), percentile(reads, 95), percentile(reads, 99),
                quarantineSeconds, Runtime.version(), System.getProperty("os.name"), System.getProperty("os.arch"),
                Runtime.getRuntime().availableProcessors());
        System.out.println(text);
        if (Files.isDirectory(REPORT.getParent())) {
            Files.writeString(REPORT, text, StandardCharsets.UTF_8);
        }
        assertThat(endToEnd).hasSize(count);
    }

    /** Create (fields as JSON, nested options included), upload, submit and run one ingestion. */
    private static String ingest(Map<String, Object> fields, byte[] bytes) throws Exception {
        Map<String, Object> all = new LinkedHashMap<>(fields);
        all.put("connectorId", "file-upload");
        HttpResponse<String> created = api.post(admin, requests(), JSON.writeValueAsString(all));
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        String request = V2Api.field(created.body(), "requestId");
        HttpResponse<String> uploaded = api.sendBytes(admin, "PUT", requests() + "/" + request + "/content", bytes, Map.of());
        assertThat(uploaded.statusCode()).as(uploaded.body()).isEqualTo(200);
        HttpResponse<String> submitted = api.post(admin, requests() + "/" + request + "/submit", null);
        assertThat(submitted.statusCode()).as(submitted.body()).isEqualTo(202);
        api.app.getBean(JobEngine.class).runAvailable();
        return request;
    }

    private static String create(String filename) throws Exception {
        return V2Api.field(api.post(admin, requests(), V2Api.json(Map.of("connectorId", "file-upload",
                "originalFilename", filename))).body(), "requestId");
    }

    private static JsonNode request(String request) throws Exception {
        return JSON.readTree(api.get(admin, requests() + "/" + request).body());
    }

    private static String workspacePath() {
        return "/api/v2/workspaces/" + workspace;
    }

    private static String requests() {
        return workspacePath() + "/ingestion-requests";
    }

    private static String assets() {
        return workspacePath() + "/assets";
    }

    private static byte[] smallCsv() {
        StringBuilder text = new StringBuilder("id,name,amount\n");
        for (int i = 0; text.length() < 980; i++) {
            text.append(String.format(Locale.ROOT, "%05d,name %d,%d.50%n", i, i, i));
        }
        return bytes(text.toString());
    }

    /** A CSV of about {@code size} bytes whose last row has one field too many. */
    private static byte[] invalidCsv(int size) {
        StringBuilder text = new StringBuilder(size + 64).append("id,name,amount\n");
        String row = "0000000001,some name,123.45\n";
        while (text.length() + row.length() < size) {
            text.append(row);
        }
        return bytes(text.append("1,2,3,4\n").toString());
    }

    private static byte[] parquet(int rows) throws Exception {
        Path directory = Files.createTempDirectory("dataorbit-parquet");
        Path file = directory.resolve("m.parquet");
        try (Connection connection = DriverManager.getConnection("jdbc:duckdb:");
                Statement statement = connection.createStatement()) {
            statement.execute("COPY (SELECT DATE '2026-12-01' + i::INTEGER AS day, i * 1.5 AS value FROM range(" + rows
                    + ") t(i)) TO '" + file + "' (FORMAT parquet)");
        }
        try {
            return Files.readAllBytes(file);
        } finally {
            Files.deleteIfExists(file);
            Files.deleteIfExists(directory);
        }
    }

    private static double percentile(List<Double> values, int percentile) {
        List<Double> sorted = values.stream().sorted().toList();
        int index = (int) Math.ceil(percentile / 100.0 * sorted.size()) - 1;
        return sorted.get(Math.max(0, Math.min(sorted.size() - 1, index)));
    }

    private static double millis(long nanos) {
        return nanos / 1_000_000.0;
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
