package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.app.V2Api.Client;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Pipeline definitions through {@code /api/v2} (#113): create, publish versions, drafts, activation,
 * validation without storing, and {@code 422 PIPELINE_DEFINITION_INVALID} with JSON Pointers.
 */
class PipelineApiTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    static final Path EXAMPLES = Path.of("..", "..", "docs", "design", "v2", "pipeline", "examples");

    static String definition(String format, String text, Boolean draft) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("format", format);
        body.put("definition", text);
        if (draft != null) {
            body.put("draft", draft);
        }
        return JSON.writeValueAsString(body);
    }

    static String example(String file) throws IOException {
        return Files.readString(EXAMPLES.resolve(file));
    }

    @Test
    void pipelinesArePublishedVersionedAndActivated() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String base = "/api/v2/workspaces/" + api.defaultWorkspace() + "/pipelines";

            HttpResponse<String> created = api.post(admin, base,
                    definition("YAML", example("valid/01-daily-sales-summary.yaml"), null));
            assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
            JsonNode version1 = JSON.readTree(created.body());
            String pipelineId = version1.get("pipelineId").asString();
            assertThat(created.headers().firstValue("Location")).hasValue(base + "/" + pipelineId + "/versions/1");
            assertThat(version1.get("versionNumber").asInt()).isEqualTo(1);
            assertThat(version1.get("active").asBoolean()).isTrue();
            assertThat(version1.get("validationState").asString()).isEqualTo("VALID");
            assertThat(version1.get("source").asString()).startsWith("# Daily revenue");
            assertThat(version1.get("sha256").asString()).hasSize(64);
            // The graph is drawn from the stored canonical form, with the plan order.
            JsonNode graph = version1.get("graph");
            assertThat(graph.get("plan").toString()).isEqualTo("[\"summarize\",\"check_summary\",\"save\"]");
            assertThat(graph.get("edges")).hasSize(4);
            assertThat(graph.get("nodes").get(0).get("summary").asString()).isEqualTo("SQL over orders");
            assertThat(graph.get("inputs").get(0).get("asset").asString()).isEqualTo("orders");

            // The same definition as JSON has the same canonical form and checksum.
            HttpResponse<String> json = api.post(admin, base + "/" + pipelineId + "/versions",
                    definition("JSON", example("valid/01-daily-sales-summary.json"), null));
            assertThat(json.statusCode()).as(json.body()).isEqualTo(201);
            JsonNode version2 = JSON.readTree(json.body());
            assertThat(version2.get("sha256").asString()).isEqualTo(version1.get("sha256").asString());
            assertThat(version2.get("canonical").asString()).isEqualTo(version1.get("canonical").asString());
            assertThat(version2.get("sourceFormat").asString()).isEqualTo("JSON");

            // An invalid draft is stored but never becomes active.
            String broken = example("valid/01-daily-sales-summary.yaml").replace("type: sql", "type: python");
            HttpResponse<String> draft = api.post(admin, base + "/" + pipelineId + "/versions",
                    definition("YAML", broken, true));
            assertThat(draft.statusCode()).as(draft.body()).isEqualTo(201);
            JsonNode version3 = JSON.readTree(draft.body());
            assertThat(version3.get("validationState").asString()).isEqualTo("INVALID");
            assertThat(version3.get("active").asBoolean()).isFalse();
            assertThat(version3.get("validationErrors").toString()).contains("/nodes/0/type");
            assertThat(version3.get("graph").isNull()).isTrue();
            JsonNode pipeline = JSON.readTree(api.get(admin, base + "/" + pipelineId).body());
            assertThat(pipeline.get("activeVersionNumber").asInt()).isEqualTo(2);
            assertThat(pipeline.get("latestVersionNumber").asInt()).isEqualTo(3);
            assertThat(pipeline.get("description").asString()).isEqualTo("Revenue and order count per region and day.");

            // Activation goes back to version 1; an invalid version cannot be activated.
            HttpResponse<String> back = api.post(admin, base + "/" + pipelineId + "/versions/1/activate", null);
            assertThat(back.statusCode()).as(back.body()).isEqualTo(200);
            assertThat(JSON.readTree(api.get(admin, base + "/" + pipelineId).body()).get("activeVersionNumber").asInt())
                    .isEqualTo(1);
            HttpResponse<String> invalid = api.post(admin, base + "/" + pipelineId + "/versions/3/activate", null);
            assertThat(invalid.statusCode()).isEqualTo(409);
            assertThat(invalid.body()).contains("PIPELINE_VERSION_INVALID");

            JsonNode versions = JSON.readTree(api.get(admin, base + "/" + pipelineId + "/versions").body());
            assertThat(versions.get("items")).hasSize(3);
            assertThat(versions.get("items").get(0).get("versionNumber").asInt()).isEqualTo(3);
            JsonNode list = JSON.readTree(api.get(admin, base).body());
            assertThat(list.get("items").get(0).get("name").asString()).isEqualTo("daily-sales-summary");

            // Versions are immutable.
            assertThat(QualityApiTest.failsWithDatabaseError(() -> api.jdbc()
                    .sql("UPDATE pipelines_definition_versions SET source_text = 'x'").update())).isTrue();
            List<String> events = api.jdbc().sql("SELECT event_type FROM platform_outbox ORDER BY event_sequence")
                    .query(String.class).list();
            assertThat(events).contains("pipelines.pipeline.created", "pipelines.version.published",
                    "pipelines.version.activated");
        }
    }

    @Test
    void invalidDefinitionsAreRefusedWithJsonPointers() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String base = "/api/v2/workspaces/" + api.defaultWorkspace() + "/pipelines";

            HttpResponse<String> semantic = api.post(admin, base,
                    definition("YAML", example("invalid/05-unknown-reference-and-file-read.yaml"), null));
            assertThat(semantic.statusCode()).isEqualTo(422);
            JsonNode problem = JSON.readTree(semantic.body());
            assertThat(problem.get("code").asString()).isEqualTo("PIPELINE_DEFINITION_INVALID");
            assertThat(problem.get("fieldErrors").toString()).contains("\"field\":\"/nodes/0/inputs\"",
                    "\"code\":\"UNKNOWN_REFERENCE\"", "\"code\":\"SQL_EXTERNAL_ACCESS\"", "/outputs/result");
            // Nothing was stored.
            assertThat(api.jdbc().sql("SELECT count(*) FROM pipelines_definitions").query(Long.class).single()).isZero();

            HttpResponse<String> yaml = api.post(admin, base, definition("YAML", "a: &x 1\nb: *x\n", null));
            assertThat(yaml.statusCode()).isEqualTo(422);
            assertThat(yaml.body()).contains("YAML_ANCHOR", "YAML_ALIAS");

            HttpResponse<String> schema = api.post(admin, base,
                    definition("JSON", example("invalid/02-missing-fields.json"), null));
            assertThat(schema.statusCode()).isEqualTo(422);
            assertThat(schema.body()).contains("SCHEMA_REQUIRED", "\"field\":\"/name\"");

            // Checking without storing answers 200 either way.
            HttpResponse<String> check = api.post(admin, base + "/validate",
                    definition("YAML", example("invalid/04-cycle.yaml"), null));
            assertThat(check.statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(check.body()).get("valid").asBoolean()).isFalse();
            assertThat(check.body()).contains("GRAPH_CYCLE");
            HttpResponse<String> ok = api.post(admin, base + "/validate",
                    definition("JSON", example("valid/03-merge-regional-orders.json"), null));
            assertThat(JSON.readTree(ok.body()).get("graph").get("plan")).hasSize(4);

            // A name is unique per workspace and cannot change between versions.
            String valid = example("valid/02-clean-customers.yaml");
            JsonNode created = JSON.readTree(api.post(admin, base, definition("YAML", valid, null)).body());
            HttpResponse<String> again = api.post(admin, base, definition("YAML", valid, null));
            assertThat(again.statusCode()).isEqualTo(409);
            assertThat(again.body()).contains("PIPELINE_NAME_TAKEN");
            HttpResponse<String> renamed = api.post(admin, base + "/" + created.get("pipelineId").asString() + "/versions",
                    definition("YAML", valid.replace("name: clean-customers", "name: other"), null));
            assertThat(renamed.statusCode()).isEqualTo(422);
            assertThat(renamed.body()).contains("NAME_MISMATCH", "\"field\":\"/name\"");

            HttpResponse<String> badFormat = api.post(admin, base, definition("TOML", valid, null));
            assertThat(badFormat.statusCode()).isEqualTo(400);
            assertThat(api.get(admin, base + "/not-a-uuid").statusCode()).isEqualTo(400);
            assertThat(api.get(admin, base + "/00000000-0000-0000-0000-000000000000").body())
                    .contains("PIPELINE_NOT_FOUND");
        }
    }

    @Test
    void viewersReadButDoNotPublish() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String base = "/api/v2/workspaces/" + workspace + "/pipelines";
            api.addMember(admin, workspace, api.createAccount(admin, "viewer", "viewer-password-1"), "VIEWER");
            Client viewer = api.signIn("viewer", "viewer-password-1");
            HttpResponse<String> refused = api.post(viewer, base,
                    definition("YAML", example("valid/02-clean-customers.yaml"), null));
            assertThat(refused.statusCode()).isEqualTo(403);
            api.post(admin, base, definition("YAML", example("valid/02-clean-customers.yaml"), null));
            assertThat(api.get(viewer, base).statusCode()).isEqualTo(200);
            assertThat(api.post(viewer, base + "/validate",
                    definition("YAML", example("valid/02-clean-customers.yaml"), null)).statusCode()).isEqualTo(200);
        }
    }
}
