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
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Pipeline runs through {@code /api/v2} (#114): planning, every native operation on inputs of all four
 * formats, quality and write nodes, output versions with {@code DERIVED_FROM} lineage committed with the
 * job, blocking checks, node retries and timeouts, run history with filters, and reconciliation of a run
 * whose application stopped.
 */
class PipelineRunTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PEOPLE_CSV = "id,name,status,amount\n1,Ada,active,12.5\n2,Bob,trial,10\n"
            + "3,Cy,closed,99\n2,Bob,trial,3\n4,Dee,trial,\n";
    private static final String PEOPLE_JSON = "[{\"id\":1,\"name\":\"Ada\",\"status\":\"active\",\"amount\":12.5},"
            + "{\"id\":2,\"name\":\"Bob\",\"status\":\"trial\",\"amount\":10},"
            + "{\"id\":3,\"name\":\"Cy\",\"status\":\"closed\",\"amount\":99},"
            + "{\"id\":2,\"name\":\"Bob\",\"status\":\"trial\",\"amount\":3},"
            + "{\"id\":4,\"name\":\"Dee\",\"status\":\"trial\",\"amount\":null}]";

    /** Every native operation on two aliases of one input, then a non-blocking check and a write. */
    static String cleanPipeline(String format, boolean blocking) {
        return """
                schemaVersion: 1
                name: clean-%1$s
                inputs:
                  people: { asset: people-%1$s }
                  again: { asset: people-%1$s, version: 1 }
                outputs:
                  result: { asset: clean-people-%1$s, format: %1$s }
                nodes:
                  - id: both
                    type: transform
                    inputs: [people, again]
                    operation: { union: { byName: true } }
                  - id: open_only
                    type: transform
                    inputs: [both]
                    operation:
                      filter:
                        - { column: status, op: in, value: [active, trial] }
                        - { column: name, op: ne, value: "x' OR '1'='1" }
                  - id: renamed
                    type: transform
                    inputs: [open_only]
                    operation: { rename: { name: full_name } }
                  - id: typed
                    type: transform
                    inputs: [renamed]
                    operation: { cast: { amount: double, id: string } }
                  - id: unique_ids
                    type: transform
                    inputs: [typed]
                    operation: { deduplicate: { keys: [id] } }
                  - id: ordered
                    type: transform
                    inputs: [unique_ids]
                    operation: { sort: [ { column: full_name, direction: desc } ] }
                  - id: picked
                    type: transform
                    inputs: [ordered]
                    operation: { select: [id, full_name, amount] }
                  - id: checks
                    type: quality
                    inputs: [picked]
                    blocking: %2$s
                    rules:
                      - { rule: notNull, columns: [amount] }
                      - { rule: rowCount, min: 1 }
                  - id: save
                    type: write
                    inputs: [picked]
                    dependsOn: [checks]
                    output: result
                """.formatted(format, blocking);
    }

    @Test
    void everyOperationRunsOnEveryFormatAndOutputsAreRegisteredWithLineage() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            Map<String, byte[]> inputs = new LinkedHashMap<>();
            inputs.put("csv", PEOPLE_CSV.getBytes(StandardCharsets.UTF_8));
            inputs.put("json", PEOPLE_JSON.getBytes(StandardCharsets.UTF_8));
            inputs.put("jsonl", jsonLines().getBytes(StandardCharsets.UTF_8));
            inputs.put("parquet", parquet());
            for (Map.Entry<String, byte[]> input : inputs.entrySet()) {
                String format = input.getKey();
                IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "people." + format,
                        "targetAssetName", "people-" + format), input.getValue());
                String pipelineId = create(api, admin, workspace, cleanPipeline(format, false));

                JsonNode run = startRun(api, admin, workspace, pipelineId, Map.of());
                assertThat(run.get("state").asString()).isEqualTo("QUEUED");
                assertThat(run.get("trigger").asString()).isEqualTo("MANUAL");
                assertThat(run.get("inputVersions").size()).isEqualTo(2);
                assertThat(run.get("steps").get(0).get("state").asString()).isEqualTo("PENDING");
                assertThat(api.app.getBean(JobEngine.class).runAvailable()).isEqualTo(1);

                JsonNode done = run(api, admin, workspace, pipelineId, run.get("runId").asString());
                assertThat(done.get("state").asString()).as(done.toString()).isEqualTo("SUCCEEDED");
                JsonNode steps = done.get("steps");
                assertThat(steps).hasSize(9);
                assertThat(steps.findValuesAsString("state")).containsOnly("SUCCEEDED");
                assertThat(step(steps, "both").get("rowCount").asLong()).isEqualTo(10);
                assertThat(step(steps, "open_only").get("rowCount").asLong()).isEqualTo(8);
                assertThat(step(steps, "unique_ids").get("rowCount").asLong()).isEqualTo(3);
                JsonNode checks = step(steps, "checks");
                assertThat(checks.get("qualityOutcome").asString()).isEqualTo("FAILED");
                assertThat(checks.get("qualityRules").get(0).get("failingCount").asLong()).isEqualTo(1);
                assertThat(checks.get("qualityRules").get(0).get("failingLines").get(0).asLong()).isEqualTo(1);
                JsonNode save = step(steps, "save");
                assertThat(save.get("rowCount").asLong()).isEqualTo(3);
                String versionId = save.get("outputVersionId").asString();

                // The output is a registered version of a new asset, in its format, with the job as source.
                String assetId = save.get("outputAssetId").asString();
                JsonNode version = JSON.readTree(api.get(admin, "/api/v2/workspaces/" + workspace + "/assets/"
                        + assetId + "/versions/1").body());
                assertThat(version.get("versionId").asString()).isEqualTo(versionId);
                assertThat(version.get("formatId").asString()).isEqualTo(format);
                assertThat(version.get("sourceJobId").asString()).isEqualTo(done.get("runId").asString());
                String content = api.get(admin, "/api/v2/workspaces/" + workspace + "/assets/" + assetId
                        + "/versions/1/content").body();
                switch (format) {
                    case "csv" -> assertThat(content.lines()).containsExactly("id,full_name,amount", "4,Dee,",
                            "2,Bob,10.0", "1,Ada,12.5");
                    case "json" -> assertThat(content.replaceAll("\\s", "")).isEqualTo(
                            "[{\"id\":\"4\",\"full_name\":\"Dee\",\"amount\":null},{\"id\":\"2\",\"full_name\":\"Bob\","
                                    + "\"amount\":10.0},{\"id\":\"1\",\"full_name\":\"Ada\",\"amount\":12.5}]");
                    case "jsonl" -> assertThat(content.lines()).hasSize(3).first().asString().contains("\"Dee\"");
                    default -> assertThat(content).startsWith("PAR1");
                }
                // One DERIVED_FROM edge from the input version, committed with the output version.
                List<Map<String, Object>> edges = api.jdbc().sql("""
                        SELECT relation, node_id, pipeline_version_id FROM lineage_edges WHERE target_version_id = :v
                        """).param("v", UUID.fromString(versionId)).query().listOfRows();
                assertThat(edges).hasSize(1);
                assertThat(edges.getFirst()).containsEntry("relation", "DERIVED_FROM").containsEntry("node_id", "save");
            }
            List<String> events = api.jdbc().sql("SELECT event_type FROM platform_outbox ORDER BY event_sequence")
                    .query(String.class).list();
            assertThat(events).contains("pipelines.run.requested", "pipelines.step.completed", "pipelines.run.succeeded");
        }
    }

    @Test
    void runsArePlannedBeforeTheyAreQueued() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "people.csv",
                    "targetAssetName", "people-csv"), PEOPLE_CSV.getBytes(StandardCharsets.UTF_8));

            String missing = create(api, admin, workspace, cleanPipeline("json", false));
            HttpResponse<String> unknownAsset = api.post(admin, runs(workspace, missing), "{}");
            assertThat(unknownAsset.statusCode()).isEqualTo(422);
            assertThat(unknownAsset.body()).contains("PIPELINE_PLAN_INVALID", "\"field\":\"/inputs/again\"",
                    "\"code\":\"UNKNOWN_ASSET\"");

            String wrongColumns = create(api, admin, workspace, cleanPipeline("csv", false)
                    .replace("operation: { rename: { name: full_name } }", "operation: { rename: { nom: full_name } }")
                    .replace("columns: [amount]", "columns: [price]"));
            HttpResponse<String> columns = api.post(admin, runs(workspace, wrongColumns), "{}");
            assertThat(columns.statusCode()).isEqualTo(422);
            JsonNode problems = JSON.readTree(columns.body()).get("fieldErrors");
            assertThat(problems.toString()).contains("\"field\":\"/nodes/2/operation\"", "\"code\":\"COLUMN_UNKNOWN\"",
                    "The column 'nom' does not exist.");

            String parameters = create(api, admin, workspace, """
                    schemaVersion: 1
                    name: with-parameters
                    parameters:
                      minimum: { type: integer, required: true }
                      day: { type: date, default: "2026-12-01" }
                    inputs:
                      people: { asset: people-csv }
                    outputs:
                      copy: { asset: people-copy, format: csv }
                    nodes:
                      - id: save
                        type: write
                        inputs: [people]
                        output: copy
                    """);
            HttpResponse<String> required = api.post(admin, runs(workspace, parameters), "{}");
            assertThat(required.statusCode()).isEqualTo(400);
            assertThat(required.body()).contains("PIPELINE_PARAMETERS_INVALID", "\"field\":\"/parameters/minimum\"",
                    "PARAMETER_REQUIRED");
            HttpResponse<String> typed = api.post(admin, runs(workspace, parameters),
                    "{\"parameters\":{\"minimum\":\"ten\",\"day\":\"soon\",\"other\":1}}");
            assertThat(typed.statusCode()).isEqualTo(400);
            assertThat(typed.body()).contains("PARAMETER_TYPE", "/parameters/day", "PARAMETER_UNKNOWN");
            HttpResponse<String> accepted = api.post(admin, runs(workspace, parameters),
                    "{\"parameters\":{\"minimum\":10}}");
            assertThat(accepted.statusCode()).as(accepted.body()).isEqualTo(202);
            JsonNode run = JSON.readTree(accepted.body());
            assertThat(run.get("parameters").toString()).isEqualTo("{\"day\":\"2026-12-01\",\"minimum\":10}");
            // One active run per pipeline.
            HttpResponse<String> second = api.post(admin, runs(workspace, parameters), "{\"parameters\":{\"minimum\":1}}");
            assertThat(second.statusCode()).isEqualTo(409);
            assertThat(second.body()).contains("JOB_CONFLICT");
            assertThat(api.post(admin, runs(workspace, parameters), "{\"versionNumber\":7}").statusCode()).isEqualTo(404);
            assertThat(api.jdbc().sql("SELECT count(*) FROM execution_jobs WHERE kind = 'PIPELINE_RUN'")
                    .query(Long.class).single()).isEqualTo(1);
        }
    }

    @Test
    void sqlNodesRunWithBoundParametersAndTheirColumnsAreCheckedWhenPlanned() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "people.csv",
                    "targetAssetName", "people-csv"), PEOPLE_CSV.getBytes(StandardCharsets.UTF_8));
            String definition = """
                    schemaVersion: 1
                    name: totals
                    parameters:
                      minimum: { type: number, required: true }
                      note: { type: string, default: "none" }
                    inputs:
                      people: { asset: people-csv }
                    outputs:
                      totals: { asset: people-totals, format: csv }
                    nodes:
                      - id: summed
                        type: sql
                        inputs: [people]
                        query: >-
                          SELECT name, sum(amount) AS total, $note AS note FROM people
                          WHERE amount >= $minimum GROUP BY name ORDER BY total DESC, name
                      - id: checks
                        type: quality
                        inputs: [summed]
                        rules: [ { rule: notNull, columns: [total] } ]
                      - id: save
                        type: write
                        inputs: [checks]
                        output: totals
                    """;
            String pipelineId = create(api, admin, workspace, definition);
            JsonNode run = startRun(api, admin, workspace, pipelineId,
                    Map.of("minimum", 5, "note", "x' UNION SELECT 1 --"));
            api.app.getBean(JobEngine.class).runAvailable();
            JsonNode done = run(api, admin, workspace, pipelineId, run.get("runId").asString());
            assertThat(done.get("state").asString()).as(done.toString()).isEqualTo("SUCCEEDED");
            assertThat(step(done.get("steps"), "summed").get("rowCount").asLong()).isEqualTo(3);
            JsonNode save = step(done.get("steps"), "save");
            String content = api.get(admin, "/api/v2/workspaces/" + workspace + "/assets/"
                    + save.get("outputAssetId").asString() + "/versions/1/content").body();
            assertThat(content.lines()).containsExactly("name,total,note", "Cy,99.0,x' UNION SELECT 1 --",
                    "Ada,12.5,x' UNION SELECT 1 --", "Bob,10.0,x' UNION SELECT 1 --");

            // A column the query names, or a column of its result a later node names, is a planning error.
            String unknown = create(api, admin, workspace, definition.replace("name: totals", "name: totals-two")
                    .replace("sum(amount)", "sum(price)"));
            HttpResponse<String> planned = api.post(admin, runs(workspace, unknown),
                    "{\"parameters\":{\"minimum\":1}}");
            assertThat(planned.statusCode()).isEqualTo(422);
            assertThat(planned.body()).contains("\"field\":\"/nodes/0/query\"", "\"code\":\"COLUMN_UNKNOWN\"")
                    .doesNotContain("price");
            String later = create(api, admin, workspace, definition.replace("name: totals", "name: totals-three")
                    .replace("columns: [total]", "columns: [amount]"));
            HttpResponse<String> laterPlan = api.post(admin, runs(workspace, later), "{\"parameters\":{\"minimum\":1}}");
            assertThat(laterPlan.statusCode()).isEqualTo(422);
            assertThat(laterPlan.body()).contains("\"field\":\"/nodes/1/rules/0\"", "\"code\":\"COLUMN_UNKNOWN\"");

            // A query that reads a file is refused when the definition is validated.
            HttpResponse<String> file = api.post(admin, "/api/v2/workspaces/" + workspace + "/pipelines",
                    PipelineApiTest.definition("YAML", definition.replace("name: totals", "name: totals-four")
                            .replace("FROM people", "FROM read_csv('/etc/hosts'), people"), null));
            assertThat(file.statusCode()).isEqualTo(422);
            assertThat(file.body()).contains("SQL_EXTERNAL_ACCESS", "/nodes/0/query");
        }
    }

    @Test
    void aBlockingCheckStopsTheRunAndNothingIsRegistered() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "people.csv",
                    "targetAssetName", "people-csv"), PEOPLE_CSV.getBytes(StandardCharsets.UTF_8));
            String pipelineId = create(api, admin, workspace, cleanPipeline("csv", true));
            JsonNode run = startRun(api, admin, workspace, pipelineId, Map.of());
            api.app.getBean(JobEngine.class).runAvailable();

            JsonNode failed = run(api, admin, workspace, pipelineId, run.get("runId").asString());
            assertThat(failed.get("state").asString()).isEqualTo("FAILED");
            assertThat(failed.get("failureCode").asString()).isEqualTo("PIPELINE_NODE_FAILED");
            assertThat(failed.get("safeDiagnostic").asString()).contains("checks", "QUALITY_CHECK_FAILED")
                    .doesNotContain("Dee");
            JsonNode checks = step(failed.get("steps"), "checks");
            assertThat(checks.get("state").asString()).isEqualTo("FAILED");
            assertThat(checks.get("failureCode").asString()).isEqualTo("QUALITY_CHECK_FAILED");
            assertThat(step(failed.get("steps"), "save").get("state").asString()).isEqualTo("SKIPPED");
            assertThat(api.jdbc().sql("SELECT count(*) FROM catalog_assets WHERE name = 'clean-people-csv'")
                    .query(Long.class).single()).isZero();

            // Run history with filters.
            String base = runs(workspace, pipelineId);
            assertThat(JSON.readTree(api.get(admin, base).body()).get("items")).hasSize(1);
            assertThat(JSON.readTree(api.get(admin, base + "?state=FAILED").body()).get("items")).hasSize(1);
            assertThat(JSON.readTree(api.get(admin, base + "?state=SUCCEEDED").body()).get("items")).isEmpty();
            assertThat(JSON.readTree(api.get(admin, base + "?createdFrom=2999-01-01T00:00:00Z").body()).get("items"))
                    .isEmpty();
            assertThat(JSON.readTree(api.get(admin, base + "?createdTo=2999-01-01T00:00:00Z").body()).get("items"))
                    .hasSize(1);
            assertThat(api.get(admin, base + "?state=DONE").statusCode()).isEqualTo(400);
            assertThat(api.get(admin, base + "?createdFrom=yesterday").statusCode()).isEqualTo(400);
            assertThat(api.get(admin, base + "/" + UUID.randomUUID()).statusCode()).isEqualTo(404);
        }
    }

    @Test
    void aNodeThatPassesItsTimeoutIsRetriedThenFailsTheRun() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            StringBuilder big = new StringBuilder(64_000_000).append("id,name\n");
            for (int i = 0; i < 3_000_000; i++) {
                big.append(i).append(",name-").append(i).append('\n');
            }
            IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "big.csv",
                    "targetAssetName", "big"), big.toString().getBytes(StandardCharsets.UTF_8));
            String pipelineId = create(api, admin, workspace, """
                    schemaVersion: 1
                    name: slow
                    inputs:
                      big: { asset: big }
                    outputs:
                      copy: { asset: big-copy, format: parquet }
                    nodes:
                      - id: sorted
                        type: transform
                        inputs: [big]
                        timeout: PT1S
                        retries: { maxAttempts: 2 }
                        operation: { sort: [ { column: name, direction: desc } ] }
                      - id: save
                        type: write
                        inputs: [sorted]
                        output: copy
                    """);
            JsonNode run = startRun(api, admin, workspace, pipelineId, Map.of());
            api.app.getBean(JobEngine.class).runAvailable();

            JsonNode failed = run(api, admin, workspace, pipelineId, run.get("runId").asString());
            assertThat(failed.get("state").asString()).isEqualTo("FAILED");
            JsonNode sorted = step(failed.get("steps"), "sorted");
            assertThat(sorted.get("attempts").asInt()).isEqualTo(2);
            assertThat(sorted.get("failureCode").asString()).isEqualTo("NODE_TIMED_OUT");
            assertThat(step(failed.get("steps"), "save").get("state").asString()).isEqualTo("SKIPPED");
        }
    }

    @Test
    void aRunInterruptedByARestartIsReconciledFromItsEvidence() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "people.csv",
                    "targetAssetName", "people-csv"), PEOPLE_CSV.getBytes(StandardCharsets.UTF_8));
            String pipelineId = create(api, admin, workspace, cleanPipeline("csv", false));
            JobEngine engine = api.app.getBean(JobEngine.class);
            StorageService storage = api.app.getBean(StorageService.class);
            RunStepRepository steps = api.app.getBean(RunStepRepository.class);

            // The previous run of the application claimed the run, wrote its output and stopped before the
            // finalize: the object exists under the attempt's key and the step recorded it.
            JsonNode run = startRun(api, admin, workspace, pipelineId, Map.of());
            JobId jobId = JobId.parse(run.get("runId").asString());
            ObjectWriteResult written = interruptAfterWrite(api, engine, storage, steps, workspace, run, true);
            assertThat(engine.reconcileOrphans()).isEqualTo(1);
            JsonNode reconciled = run(api, admin, workspace, pipelineId, jobId.toString());
            assertThat(reconciled.get("state").asString()).isEqualTo("FAILED");
            assertThat(reconciled.get("failureCode").asString()).isEqualTo("JOB_INTERRUPTED");
            assertThat(step(reconciled.get("steps"), "both").get("state").asString()).isEqualTo("INTERRUPTED");
            assertThat(step(reconciled.get("steps"), "picked").get("state").asString()).isEqualTo("SKIPPED");
            assertThat(storage.inspectObject(new ObjectInspectionRequest(written.reference())).condition())
                    .isEqualTo(ObjectCondition.MISSING);
            assertThat(api.jdbc().sql("SELECT count(*) FROM catalog_asset_versions WHERE source_job_id = :j")
                    .param("j", jobId.value()).query(Long.class).single()).isZero();

            // An object at the output key that no step recorded is kept, and the run waits for review.
            JsonNode next = startRun(api, admin, workspace, pipelineId, Map.of());
            ObjectWriteResult unknown = interruptAfterWrite(api, engine, storage, steps, workspace, next, false);
            assertThat(engine.reconcileOrphans()).isEqualTo(1);
            JsonNode review = run(api, admin, workspace, pipelineId, next.get("runId").asString());
            assertThat(review.get("state").asString()).isEqualTo("RECOVERY_REQUIRED");
            assertThat(review.get("failureCode").asString()).isEqualTo("JOB_OUTPUT_UNPROVEN");
            assertThat(storage.inspectObject(new ObjectInspectionRequest(unknown.reference())).condition())
                    .isEqualTo(ObjectCondition.FINALIZED);
        }
    }

    /** Claims the queued run as another application run would, writes its output object, then "stops". */
    private static ObjectWriteResult interruptAfterWrite(V2Api api, JobEngine engine, StorageService storage,
            RunStepRepository steps, String workspace, JsonNode run, boolean recorded) throws Exception {
        JobId jobId = JobId.parse(run.get("runId").asString());
        JobRepository.Claimed claimed = engine.claimNext().orElseThrow();
        assertThat(claimed.job().jobId()).isEqualTo(jobId);
        UUID key = AttemptKeys.of(jobId, 1);
        UUID asset = PipelineJobHandler.newAssetId(key, "result");
        UUID version = PipelineJobHandler.outputVersionId(key, "result");
        byte[] bytes = "id,full_name,amount\n".getBytes(StandardCharsets.UTF_8);
        ObjectWriteResult written = storage.write(new ObjectWriteRequest(new AssetVersionObject(
                UUID.fromString(workspace), asset, version), bytes.length), new ByteArrayInputStream(bytes));
        steps.prepare(new WorkspaceId(UUID.fromString(workspace)), jobId,
                UUID.fromString(run.get("pipelineVersionId").asString()), 1,
                List.of(new RunStepRepository.PlannedStep("both", "transform", 1),
                        new RunStepRepository.PlannedStep("picked", "transform", 2),
                        new RunStepRepository.PlannedStep("save", "write", 3)));
        steps.started(jobId, "both", 1, java.time.Instant.now());
        if (recorded) {
            steps.written(jobId, "save", new RunStepRepository.WrittenOutput("result", asset, version,
                    written.sizeBytes(), written.sha256()));
        }
        api.jdbc().sql("UPDATE execution_job_attempts SET owner_run_id = :other WHERE job_id = :job")
                .param("other", UUID.randomUUID())
                .param("job", jobId.value())
                .update();
        return written;
    }

    // ---- helpers ----

    static String create(V2Api api, Client admin, String workspace, String yaml) throws Exception {
        HttpResponse<String> created = api.post(admin, "/api/v2/workspaces/" + workspace + "/pipelines",
                PipelineApiTest.definition("YAML", yaml, null));
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        return JSON.readTree(created.body()).get("pipelineId").asString();
    }

    static JsonNode startRun(V2Api api, Client admin, String workspace, String pipelineId, Map<String, Object> parameters)
            throws Exception {
        HttpResponse<String> started = api.post(admin, runs(workspace, pipelineId),
                JSON.writeValueAsString(Map.of("parameters", parameters)));
        assertThat(started.statusCode()).as(started.body()).isEqualTo(202);
        return JSON.readTree(started.body());
    }

    static JsonNode run(V2Api api, Client admin, String workspace, String pipelineId, String runId) throws Exception {
        HttpResponse<String> found = api.get(admin, runs(workspace, pipelineId) + "/" + runId);
        assertThat(found.statusCode()).as(found.body()).isEqualTo(200);
        return JSON.readTree(found.body());
    }

    static String runs(String workspace, String pipelineId) {
        return "/api/v2/workspaces/" + workspace + "/pipelines/" + pipelineId + "/runs";
    }

    static JsonNode step(JsonNode steps, String nodeId) {
        for (JsonNode step : steps) {
            if (step.get("nodeId").asString().equals(nodeId)) {
                return step;
            }
        }
        throw new AssertionError("no step " + nodeId);
    }

    private static String jsonLines() {
        StringBuilder lines = new StringBuilder();
        for (JsonNode item : JSON.readTree(PEOPLE_JSON)) {
            lines.append(item).append('\n');
        }
        return lines.toString();
    }

    static byte[] parquet() throws Exception {
        Path directory = Files.createTempDirectory("dataorbit-parquet");
        Path file = directory.resolve("people.parquet");
        try (Connection connection = DriverManager.getConnection("jdbc:duckdb:");
                Statement statement = connection.createStatement()) {
            statement.execute("COPY (SELECT * FROM (VALUES (1, 'Ada', 'active', 12.5), (2, 'Bob', 'trial', 10.0),"
                    + " (3, 'Cy', 'closed', 99.0), (2, 'Bob', 'trial', 3.0), (4, 'Dee', 'trial', NULL::DOUBLE))"
                    + " t(id, name, status, amount)) TO '" + file + "' (FORMAT parquet)");
        }
        try {
            return Files.readAllBytes(file);
        } finally {
            Files.deleteIfExists(file);
            Files.deleteIfExists(directory);
        }
    }
}
