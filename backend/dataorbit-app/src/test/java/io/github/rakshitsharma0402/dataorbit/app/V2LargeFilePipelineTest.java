package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.execution.application.JobEngine;
import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * The DuckDB SQL budget of specification 08 (#118): a pipeline whose SQL node scans the 250,000,000
 * byte CSV of the large-file run, filters and groups it, and writes the result as Parquet, with
 * DuckDB's {@code memory_limit} at 512 MiB, and the same input through a query that only counts, so
 * the cost of loading the input and of the query can be told apart. The run is timed from the run request to
 * {@code SUCCEEDED} ({@code JobEngine.runAvailable()}); the process's peak resident memory (Linux
 * {@code VmHWM}, elsewhere sampled with {@code ps}) is reported against 1.25 GiB. Opt-in through the
 * {@code large-file} profile; the report is {@code dataorbit-app/target/v2-large-file-pipeline-report.txt}.
 */
@Tag("large-file-v2")
class V2LargeFilePipelineTest {

    private static final double BUDGET_SECONDS = 15.0;
    private static final long RSS_BUDGET = 1280L * 1024 * 1024;

    @Test
    void sqlOverA250MbCsvRunsWithinTheBudget() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false", "dataorbit.processing.duckdb-memory-limit=512MB");
                RssSampler rss = new RssSampler()) {
            V2Api.Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String base = "/api/v2/workspaces/" + workspace;
            V2LargeFileIngestionTest.Run ingested = V2LargeFileIngestionTest.ingest(api, HttpClient.newHttpClient(), admin,
                    base, Map.of("originalFilename", "large.csv", "targetAssetName", "large"));
            assertThat(ingested.assetId()).isNotBlank();
            String pipelineId = PipelineRunTest.create(api, admin, workspace, """
                    schemaVersion: 1
                    name: large-buckets
                    parameters:
                      minimum: { type: number, required: true }
                    inputs:
                      large: { asset: large }
                    outputs:
                      buckets: { asset: large-buckets, format: parquet }
                    nodes:
                      - id: buckets
                        type: sql
                        inputs: [large]
                        query: >-
                          SELECT id % 1000 AS bucket, count(*) AS rows, sum(amount) AS total, max(name) AS name
                          FROM large WHERE amount >= $minimum GROUP BY bucket ORDER BY bucket
                      - id: save
                        type: write
                        inputs: [buckets]
                        output: buckets
                    """);

            long requested = System.nanoTime();
            JsonNode started = PipelineRunTest.startRun(api, admin, workspace, pipelineId, Map.of("minimum", 100));
            long queued = System.nanoTime();
            api.app.getBean(JobEngine.class).runAvailable();
            long finished = System.nanoTime();
            JsonNode run = PipelineRunTest.run(api, admin, workspace, pipelineId, started.get("runId").asString());
            assertThat(run.get("state").asString()).as(run.toString()).isEqualTo("SUCCEEDED");
            JsonNode sql = PipelineRunTest.step(run.get("steps"), "buckets");
            JsonNode save = PipelineRunTest.step(run.get("steps"), "save");
            assertThat(sql.get("rowCount").asLong()).isEqualTo(1000);

            // The same input through a query that only counts: the difference is the cost of the query itself.
            String countId = PipelineRunTest.create(api, admin, workspace, """
                    schemaVersion: 1
                    name: large-count
                    inputs:
                      large: { asset: large }
                    outputs:
                      counted: { asset: large-count, format: parquet }
                    nodes:
                      - { id: counted, type: sql, inputs: [large], query: "SELECT count(*) AS n FROM large" }
                      - { id: save, type: write, inputs: [counted], output: counted }
                    """);
            JsonNode count = PipelineRunTest.startRun(api, admin, workspace, countId, Map.of());
            api.app.getBean(JobEngine.class).runAvailable();
            JsonNode counted = PipelineRunTest.run(api, admin, workspace, countId, count.get("runId").asString());
            assertThat(counted.get("state").asString()).isEqualTo("SUCCEEDED");
            double loadAndCount = seconds(PipelineRunTest.step(counted.get("steps"), "counted"));

            double total = (finished - requested) / 1e9;
            long peak = rss.peak();
            String text = String.format(Locale.ROOT, """
                    DataOrbit v2 large-file pipeline run (V2LargeFilePipelineTest)
                    input: 250,000,000 bytes generated CSV (ingested first: %.2f s); DuckDB memory_limit 512MB
                    query: SELECT id %% 1000, count(*), sum(amount), max(name) ... WHERE amount >= $minimum GROUP BY 1, written as Parquet
                    run request (check, plan with DuckDB, queue): %.2f s
                    SQL node: %.2f s, %d rows; write node: %.2f s
                    run request to SUCCEEDED: %.2f s   [budget: <= 15 s]
                    same input, SELECT count(*) only (load plus a trivial query): %.2f s
                    peak resident memory of the process (%s): %.0f MiB   [budget: <= 1280 MiB]
                    heap cap (-Xmx): %.0f MiB
                    java: %s, %s %s, %d processors
                    """, ingested.ingestSeconds(), (queued - requested) / 1e9, seconds(sql), sql.get("rowCount").asLong(),
                    seconds(save), total, loadAndCount, rss.method(), peak / 1048576.0, Runtime.getRuntime().maxMemory() / 1048576.0,
                    Runtime.version(), System.getProperty("os.name"), System.getProperty("os.arch"),
                    Runtime.getRuntime().availableProcessors());
            System.out.println(text);
            Path target = Path.of("target");
            if (Files.isDirectory(target)) {
                Files.writeString(target.resolve("v2-large-file-pipeline-report.txt"), text, StandardCharsets.UTF_8);
            }
            assertThat(total).isLessThanOrEqualTo(BUDGET_SECONDS);
            assertThat(peak).isLessThanOrEqualTo(RSS_BUDGET);
        }
    }

    private static double seconds(JsonNode step) {
        return Duration.between(Instant.parse(step.get("startedAt").asString()),
                Instant.parse(step.get("finishedAt").asString())).toNanos() / 1e9;
    }

    /**
     * The process's peak resident set size: {@code VmHWM} where {@code /proc} has it (Linux), otherwise
     * the largest {@code ps -o rss=} sample taken every 100 ms while the test runs (macOS).
     */
    static final class RssSampler implements AutoCloseable {
        private static final Path STATUS = Path.of("/proc/self/status");
        private final AtomicLong sampled = new AtomicLong();
        private final Thread thread;

        RssSampler() {
            thread = Thread.ofPlatform().daemon().start(() -> {
                while (!Thread.currentThread().isInterrupted()) {
                    sampled.accumulateAndGet(psRss(), Math::max);
                    try {
                        Thread.sleep(100);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            });
        }

        String method() {
            return Files.isReadable(STATUS) ? "VmHWM" : "ps samples";
        }

        long peak() throws IOException {
            if (Files.isReadable(STATUS)) {
                for (String line : Files.readAllLines(STATUS)) {
                    if (line.startsWith("VmHWM:")) {
                        return Long.parseLong(line.replaceAll("[^0-9]", "")) * 1024;
                    }
                }
            }
            return sampled.get();
        }

        private static long psRss() {
            if (Files.isReadable(STATUS)) {
                return 0;
            }
            try {
                Process ps = new ProcessBuilder("ps", "-o", "rss=", "-p", Long.toString(ProcessHandle.current().pid()))
                        .redirectErrorStream(true).start();
                String out = new String(ps.getInputStream().readAllBytes(), StandardCharsets.US_ASCII).trim();
                ps.waitFor();
                return out.isEmpty() ? 0 : Long.parseLong(out) * 1024;
            } catch (IOException | NumberFormatException e) {
                return 0;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return 0;
            }
        }

        @Override
        public void close() {
            thread.interrupt();
        }
    }
}
