package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.app.V2Api.Client;
import io.github.rakshitsharma0402.dataorbit.execution.api.AttemptKeys;
import io.github.rakshitsharma0402.dataorbit.execution.application.JobEngine;
import io.github.rakshitsharma0402.dataorbit.execution.application.JobRepository;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import io.github.rakshitsharma0402.dataorbit.pipelines.application.PipelineJobHandler;
import io.github.rakshitsharma0402.dataorbit.pipelines.application.RunStepRepository;
import io.github.rakshitsharma0402.dataorbit.storage.api.AssetVersionObject;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectCondition;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectInspectionRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectWriteRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectWriteResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Acceptance evidence of V2 Milestone 4 (#118, book 9.12): a scheduled SQL pipeline runs on an
 * ingested asset through the real schedule ticker and job executor and registers its output; a run
 * interrupted by a real restart of the application is reconciled from its evidence and the pipeline
 * runs again; and the pipeline run overhead of specification 08 is measured on a 10-node native
 * pipeline over a 1 MB input. The DuckDB SQL budget on 250 MB is measured by
 * {@code V2LargeFilePipelineTest} in the {@code large-file} profile. Timings are written to
 * {@code target/pipeline-budget-report.txt}.
 */
class M4AcceptanceTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Path REPORT = Path.of("target", "pipeline-budget-report.txt");
    private static final String ORDERS = "order_id,region,amount\n1,north,12.5\n2,south,40\n3,north,7.5\n"
            + "4,east,3\n5,south,60\n6,north,30\n";
    private static final int MEASURED_RUNS = 5;

    @Test
    void aScheduledSqlPipelineRunsOnAnIngestedAssetAndRegistersItsOutput() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=true", "dataorbit.schedules.interval=1s")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "orders.csv",
                    "targetAssetName", "orders"), ORDERS.getBytes(StandardCharsets.UTF_8));
            waitFor(() -> api.jdbc().sql("SELECT count(*) FROM catalog_asset_versions").query(Long.class).single() == 1);

            Instant at = Instant.now().plusSeconds(3).truncatedTo(ChronoUnit.SECONDS);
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
                    schedules:
                      - at: "%s"
                        parameters: { minimum: 10 }
                    """.formatted(at));

            // The application's own ticker fires the slot and its executor runs the job; nothing here starts it.
            String schedules = "/api/v2/workspaces/" + workspace + "/pipelines/" + pipelineId + "/schedules";
            waitFor(() -> JSON.readTree(api.get(admin, schedules).body()).get("items").get(0).path("lastRunId").isString());
            JsonNode schedule = JSON.readTree(api.get(admin, schedules).body()).get("items").get(0);
            assertThat(schedule.get("lastOutcome").asString()).isEqualTo("STARTED");
            assertThat(schedule.get("state").asString()).isEqualTo("FINISHED");
            String runId = schedule.get("lastRunId").asString();
            waitFor(() -> List.of("SUCCEEDED", "FAILED", "RECOVERY_REQUIRED", "CANCELLED")
                    .contains(PipelineRunTest.run(api, admin, workspace, pipelineId, runId).get("state").asString()));

            JsonNode run = PipelineRunTest.run(api, admin, workspace, pipelineId, runId);
            assertThat(run.get("state").asString()).as(run.toString()).isEqualTo("SUCCEEDED");
            assertThat(run.get("trigger").asString()).isEqualTo("SCHEDULE");
            assertThat(run.get("parameters").get("minimum").asInt()).isEqualTo(10);
            assertThat(Instant.parse(run.get("createdAt").asString())).isAfterOrEqualTo(at);
            assertThat(PipelineRunTest.step(run.get("steps"), "totals_by_region").get("rowCount").asLong()).isEqualTo(2);
            JsonNode save = PipelineRunTest.step(run.get("steps"), "save");
            String output = save.get("outputAssetId").asString();
            JsonNode version = JSON.readTree(api.get(admin, "/api/v2/workspaces/" + workspace + "/assets/" + output
                    + "/versions/1").body());
            assertThat(version.get("formatId").asString()).isEqualTo("parquet");
            assertThat(version.get("sourceJobId").asString()).isEqualTo(runId);
            JsonNode schema = JSON.readTree(api.get(admin, "/api/v2/workspaces/" + workspace + "/assets/" + output
                    + "/versions/1/schema").body());
            assertThat(schema.get("fields")).extracting(field -> field.get("name").asString())
                    .containsExactly("region", "orders", "total");
            assertThat(api.jdbc().sql("SELECT count(*) FROM lineage_edges WHERE relation = 'DERIVED_FROM' AND job_id = :j")
                    .param("j", UUID.fromString(runId)).query(Long.class).single()).isEqualTo(1);
        }
    }

    @Test
    void aRunInterruptedByARestartIsReconciledAndThePipelineRunsAgain() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "orders.csv",
                    "targetAssetName", "orders"), ORDERS.getBytes(StandardCharsets.UTF_8));
            String pipelineId = PipelineRunTest.create(api, admin, workspace, """
                    schemaVersion: 1
                    name: copy-orders
                    inputs:
                      orders: { asset: orders }
                    outputs:
                      result: { asset: orders-copy, format: csv }
                    nodes:
                      - id: kept
                        type: transform
                        inputs: [orders]
                        operation: { select: [order_id, region, amount] }
                      - id: save
                        type: write
                        inputs: [kept]
                        output: result
                    """);

            // The first application claims the run and gets as far as writing its output; then it stops,
            // before the finalize transaction that registers outputs.
            JsonNode started = PipelineRunTest.startRun(api, admin, workspace, pipelineId, Map.of());
            JobId jobId = JobId.parse(started.get("runId").asString());
            JobRepository.Claimed claimed = api.app.getBean(JobEngine.class).claimNext().orElseThrow();
            assertThat(claimed.job().jobId()).isEqualTo(jobId);
            UUID key = AttemptKeys.of(jobId, 1);
            UUID asset = PipelineJobHandler.newAssetId(key, "result");
            UUID versionId = PipelineJobHandler.outputVersionId(key, "result");
            byte[] bytes = "order_id,region,amount\n1,north,12.5\n".getBytes(StandardCharsets.UTF_8);
            ObjectWriteResult written = api.app.getBean(StorageService.class).write(new ObjectWriteRequest(
                    new AssetVersionObject(UUID.fromString(workspace), asset, versionId), bytes.length),
                    new ByteArrayInputStream(bytes));
            RunStepRepository steps = api.app.getBean(RunStepRepository.class);
            steps.prepare(new WorkspaceId(UUID.fromString(workspace)), jobId,
                    UUID.fromString(started.get("pipelineVersionId").asString()), 1,
                    List.of(new RunStepRepository.PlannedStep("kept", "transform", 1),
                            new RunStepRepository.PlannedStep("save", "write", 2)));
            steps.started(jobId, "kept", 1, Instant.now());
            steps.written(jobId, "save", new RunStepRepository.WrittenOutput("result", asset, versionId,
                    written.sizeBytes(), written.sha256()));
            assertThat(api.jdbc().sql("SELECT state FROM execution_jobs WHERE job_id = :j").param("j", jobId.value())
                    .query(String.class).single()).isEqualTo("RUNNING");

            // A real restart: a new application on the same database and storage. Its executor reconciles
            // the attempt the stopped application owned from the evidence alone, then runs new work.
            api.restart("dataorbit.jobs.enabled=true");
            waitFor(() -> !"RUNNING".equals(PipelineRunTest.run(api, admin, workspace, pipelineId, jobId.toString())
                    .get("state").asString()));
            JsonNode reconciled = PipelineRunTest.run(api, admin, workspace, pipelineId, jobId.toString());
            assertThat(reconciled.get("state").asString()).isEqualTo("FAILED");
            assertThat(reconciled.get("failureCode").asString()).isEqualTo("JOB_INTERRUPTED");
            assertThat(PipelineRunTest.step(reconciled.get("steps"), "kept").get("state").asString()).isEqualTo("INTERRUPTED");
            assertThat(PipelineRunTest.step(reconciled.get("steps"), "save").get("state").asString()).isEqualTo("SKIPPED");
            assertThat(api.app.getBean(StorageService.class).inspectObject(
                    new ObjectInspectionRequest(written.reference())).condition()).isEqualTo(ObjectCondition.MISSING);
            assertThat(api.jdbc().sql("SELECT count(*) FROM catalog_asset_versions WHERE source_job_id = :j")
                    .param("j", jobId.value()).query(Long.class).single()).isZero();

            JsonNode again = PipelineRunTest.startRun(api, admin, workspace, pipelineId, Map.of());
            String againId = again.get("runId").asString();
            waitFor(() -> "SUCCEEDED".equals(PipelineRunTest.run(api, admin, workspace, pipelineId, againId)
                    .get("state").asString()));
            JsonNode save = PipelineRunTest.step(PipelineRunTest.run(api, admin, workspace, pipelineId, againId)
                    .get("steps"), "save");
            String content = api.get(admin, "/api/v2/workspaces/" + workspace + "/assets/"
                    + save.get("outputAssetId").asString() + "/versions/1/content").body();
            assertThat(content.lines()).hasSize(7).first().isEqualTo("order_id,region,amount");
        }
    }

    @Test
    void pipelineRunOverheadIsMeasuredOnATenNodeNativePipeline() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            byte[] input = oneMegabyteCsv();
            IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "events.csv",
                    "targetAssetName", "events"), input);
            String pipelineId = PipelineRunTest.create(api, admin, workspace, tenNodes());
            JobEngine engine = api.app.getBean(JobEngine.class);

            List<Double> totals = new ArrayList<>();
            List<Double> engineTimes = new ArrayList<>();
            List<Double> planning = new ArrayList<>();
            List<Double> perNode = new ArrayList<>();
            for (int i = 0; i <= MEASURED_RUNS; i++) {
                long requested = System.nanoTime();
                JsonNode started = PipelineRunTest.startRun(api, admin, workspace, pipelineId, Map.of());
                long queued = System.nanoTime();
                engine.runAvailable();
                long finished = System.nanoTime();
                JsonNode run = PipelineRunTest.run(api, admin, workspace, pipelineId, started.get("runId").asString());
                assertThat(run.get("state").asString()).as(run.toString()).isEqualTo("SUCCEEDED");
                assertThat(run.get("steps")).hasSize(10);
                double engineSeconds = 0;
                for (JsonNode step : run.get("steps")) {
                    engineSeconds += Duration.between(Instant.parse(step.get("startedAt").asString()),
                            Instant.parse(step.get("finishedAt").asString())).toNanos() / 1e9;
                }
                double total = (finished - requested) / 1e9;
                if (i == 0) {
                    continue; // the first run warms up the JVM and DuckDB
                }
                totals.add(total);
                engineTimes.add(engineSeconds);
                planning.add((queued - requested) / 1e9);
                perNode.add((total - engineSeconds) / 10);
            }
            double medianPerNode = median(perNode);
            String text = String.format(Locale.ROOT, """
                    DataOrbit M4 pipeline budgets (M4AcceptanceTest); jobs run by JobEngine.runAvailable()
                    input: %,d bytes CSV, %,d rows; pipeline: 9 transform nodes and 1 write node (CSV output)
                    %d measured runs after one warm-up run:
                      request to SUCCEEDED: median %.3f s, max %.3f s
                      POST /runs (check, plan with DuckDB, queue): median %.3f s
                      sum of the steps' own times (engine work): median %.3f s
                      overhead per node (total minus step times, divided by 10): median %.1f ms, max %.1f ms   [budget: <= 500 ms]
                    java: %s, %s %s, %d processors
                    """, input.length, input.length / 50, MEASURED_RUNS, median(totals), max(totals), median(planning),
                    median(engineTimes), medianPerNode * 1000, max(perNode) * 1000, Runtime.version(),
                    System.getProperty("os.name"), System.getProperty("os.arch"), Runtime.getRuntime().availableProcessors());
            System.out.println(text);
            write(text);
            assertThat(medianPerNode).isLessThanOrEqualTo(0.5);
        }
    }

    /** Nine native transformations and a write, in a chain. */
    private static String tenNodes() {
        return """
                schemaVersion: 1
                name: ten-nodes
                inputs:
                  events: { asset: events }
                outputs:
                  result: { asset: events-clean, format: csv }
                nodes:
                  - { id: n1, type: transform, inputs: [events], operation: { filter: [ { column: amount, op: ge, value: 0 } ] } }
                  - { id: n2, type: transform, inputs: [n1], operation: { rename: { kind: category } } }
                  - { id: n3, type: transform, inputs: [n2], operation: { cast: { amount: double } } }
                  - { id: n4, type: transform, inputs: [n3], operation: { deduplicate: { keys: [event_id] } } }
                  - { id: n5, type: transform, inputs: [n4], operation: { filter: [ { column: category, op: ne, value: "none" } ] } }
                  - { id: n6, type: transform, inputs: [n5], operation: { select: [event_id, category, amount, note] } }
                  - { id: n7, type: transform, inputs: [n6], operation: { sort: [ { column: event_id, direction: asc } ] } }
                  - { id: n8, type: transform, inputs: [n7], operation: { rename: { note: comment } } }
                  - { id: n9, type: transform, inputs: [n8], operation: { cast: { event_id: string } } }
                  - { id: save, type: write, inputs: [n9], output: result }
                """;
    }

    /** About 1,000,000 bytes of CSV in rows of 50 bytes. */
    private static byte[] oneMegabyteCsv() {
        StringBuilder csv = new StringBuilder("event_id,kind,amount,note\n");
        String[] kinds = {"click", "view", "order", "refund"};
        for (int i = 1; csv.length() < 1_000_000 - 50; i++) {
            String row = String.format(Locale.ROOT, "%08d,%s,%d.%02d,", i, kinds[i % 4], i % 1000, i % 100);
            csv.append(row).append("x".repeat(Math.max(1, 49 - row.length()))).append('\n');
        }
        return csv.toString().getBytes(StandardCharsets.US_ASCII);
    }

    private interface Check {
        boolean done() throws Exception;
    }

    /** Polls a condition of the running application, which works on its own threads. */
    private static void waitFor(Check check) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        while (!check.done()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("condition not reached within 60 s");
            }
            Thread.sleep(100);
        }
    }

    private static double median(List<Double> values) {
        List<Double> sorted = values.stream().sorted().toList();
        int middle = sorted.size() / 2;
        return sorted.size() % 2 == 1 ? sorted.get(middle) : (sorted.get(middle - 1) + sorted.get(middle)) / 2;
    }

    private static double max(List<Double> values) {
        return values.stream().mapToDouble(Double::doubleValue).max().orElse(0);
    }

    private static void write(String text) throws IOException {
        if (Files.isDirectory(REPORT.getParent())) {
            Files.writeString(REPORT, text, StandardCharsets.UTF_8);
        }
    }
}
