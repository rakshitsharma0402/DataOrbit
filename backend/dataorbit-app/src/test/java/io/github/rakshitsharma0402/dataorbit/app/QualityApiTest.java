package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.app.V2Api.Client;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * v2 data quality end to end (#109): rule sets per asset, evaluation and profiling during ingestion,
 * reports and profiles recorded in the ingestion finalize transaction, and the quality endpoints.
 */
class QualityApiTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final byte[] PEOPLE = "id,name,age\n1,Ada,36\n2,Grace,45\n".getBytes(StandardCharsets.UTF_8);
    private static final byte[] PEOPLE_WITH_PROBLEMS =
            "id,name,age\n1,Ada,36\n2,,151\n2,Linus,x\n4,Ken,\n".getBytes(StandardCharsets.UTF_8);

    @Test
    void ingestionProfilesEveryVersionAndEvaluatesTheAssetsRules() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String first = IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "people.csv"), PEOPLE);
            String asset = field(api.get(admin, requestPath(workspace, first)).body(), "assetId");
            String assetPath = "/api/v2/workspaces/" + workspace + "/assets/" + asset;

            // A new asset has no rules yet: its first version gets a passing report with no results, and a profile.
            JsonNode firstReports = JSON.readTree(api.get(admin, assetPath + "/versions/1/quality-reports").body());
            assertThat(firstReports.get("items")).hasSize(1);
            assertThat(firstReports.get("items").get(0).get("outcome").asString()).isEqualTo("PASSED");
            assertThat(firstReports.get("items").get(0).get("results")).isEmpty();
            JsonNode profile = JSON.readTree(api.get(admin, assetPath + "/versions/1/profile").body());
            assertThat(profile.get("rowCount").asLong()).isEqualTo(2);
            assertThat(profile.get("columns").get(2).toString())
                    .isEqualTo("{\"name\":\"age\",\"emptyCount\":0,\"numeric\":true,\"minimum\":\"36\",\"maximum\":\"45\"}");
            JsonNode noRules = JSON.readTree(api.get(admin, assetPath + "/quality-rules").body());
            assertThat(noRules.get("revision").asInt()).isZero();

            List<Map<String, Object>> rules = List.of(
                    rule("NOT_NULL", "name", Map.of()),
                    rule("UNIQUE", "id", Map.of()),
                    rule("RANGE", "age", Map.of("min", 0, "max", 130, "severity", "WARNING")),
                    rule("ROW_COUNT", null, Map.of("min", 1)));
            HttpResponse<String> defined = api.send("PUT", assetPath + "/quality-rules",
                    body(Map.of("rules", rules)), admin, true);
            assertThat(defined.statusCode()).as(defined.body()).isEqualTo(200);
            JsonNode ruleSet = JSON.readTree(defined.body());
            assertThat(ruleSet.get("revision").asInt()).isEqualTo(1);
            assertThat(ruleSet.get("rules")).hasSize(4);
            assertThat(ruleSet.get("rules").get(2).get("severity").asString()).isEqualTo("WARNING");
            assertThat(api.get(admin, assetPath + "/quality-rules").body()).isEqualTo(defined.body());

            Map<String, Object> next = new LinkedHashMap<>();
            next.put("targetAssetId", asset);
            next.put("originalFilename", "people-2.csv");
            String second = IngestionApiTest.ingest(api, admin, workspace, next, PEOPLE_WITH_PROBLEMS);
            String request = api.get(admin, requestPath(workspace, second)).body();
            // Failing rules are a result: the version is registered and the job succeeds.
            assertThat(request).contains("\"disposition\":\"REGISTERED\"");
            assertThat(api.get(admin, "/api/v2/workspaces/" + workspace + "/jobs/" + field(request, "jobId")).body())
                    .contains("\"state\":\"SUCCEEDED\"");

            JsonNode report = JSON.readTree(api.get(admin, assetPath + "/versions/2/quality-reports").body())
                    .get("items").get(0);
            assertThat(report.get("outcome").asString()).isEqualTo("FAILED");
            assertThat(report.get("ruleSetRevision").asInt()).isEqualTo(1);
            assertThat(report.get("jobId").asString()).isEqualTo(field(request, "jobId"));
            JsonNode results = report.get("results");
            assertThat(results.get(0).get("status").asString()).isEqualTo("FAILED");
            assertThat(results.get(0).get("failingLines").toString()).isEqualTo("[3]");
            assertThat(results.get(1).get("failingLines").toString()).isEqualTo("[4]");
            assertThat(results.get(2).get("status").asString()).isEqualTo("FAILED");
            assertThat(results.get(2).get("failingCount").asLong()).isEqualTo(2);
            assertThat(results.get(3).get("status").asString()).isEqualTo("PASSED");
            assertThat(results.get(3).get("metrics").get("rows").asLong()).isEqualTo(4);
            // Reports never hold data values.
            assertThat(report.toString()).doesNotContain("Linus", "Ken");

            JsonNode secondProfile = JSON.readTree(api.get(admin, assetPath + "/versions/2/profile").body());
            assertThat(secondProfile.get("columns").get(1).get("emptyCount").asLong()).isEqualTo(1);
            assertThat(secondProfile.get("columns").get(2).get("numeric").asBoolean()).isFalse();

            List<String> events = api.jdbc().sql("SELECT event_type FROM platform_outbox ORDER BY event_sequence")
                    .query(String.class).list();
            assertThat(events).contains("quality.rule-set.defined", "quality.report.recorded",
                    "quality.evaluation.failed");
            // Reports and profiles are append-only.
            assertThat(failsWithDatabaseError(() -> api.jdbc().sql("DELETE FROM quality_profiles").update())).isTrue();
            assertThat(failsWithDatabaseError(
                    () -> api.jdbc().sql("UPDATE quality_reports SET outcome = 'PASSED'").update())).isTrue();
        }
    }

    @Test
    void rulesApplyToJsonLinesToo() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            byte[] lines = "{\"id\":1,\"kind\":\"a\"}\n{\"id\":2,\"kind\":\"z\"}\n".getBytes(StandardCharsets.UTF_8);
            String first = IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "events.jsonl"), lines);
            String asset = field(api.get(admin, requestPath(workspace, first)).body(), "assetId");
            String assetPath = "/api/v2/workspaces/" + workspace + "/assets/" + asset;
            api.send("PUT", assetPath + "/quality-rules", body(Map.of("rules", List.of(
                    rule("ALLOWED_VALUES", "kind", Map.of("values", List.of("a", "b"))),
                    rule("PATTERN", "kind", Map.of("pattern", "[a-c]"))))), admin, true);

            Map<String, Object> next = new LinkedHashMap<>();
            next.put("targetAssetId", asset);
            next.put("originalFilename", "events-2.jsonl");
            IngestionApiTest.ingest(api, admin, workspace, next, lines);

            JsonNode results = JSON.readTree(api.get(admin, assetPath + "/versions/2/quality-reports").body())
                    .get("items").get(0).get("results");
            assertThat(results.get(0).get("failingLines").toString()).isEqualTo("[2]");
            assertThat(results.get(1).get("failingLines").toString()).isEqualTo("[2]");
        }
    }

    @Test
    void invalidRulesAreRefusedFieldByFieldAndViewersOnlyRead() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String first = IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "people.csv"), PEOPLE);
            String asset = field(api.get(admin, requestPath(workspace, first)).body(), "assetId");
            String assetPath = "/api/v2/workspaces/" + workspace + "/assets/" + asset;

            HttpResponse<String> invalid = api.send("PUT", assetPath + "/quality-rules", body(Map.of("rules",
                    List.of(rule("RANGE", "age", Map.of("min", 10, "max", 1)), rule("PATTERN", "name",
                            Map.of("pattern", "("))))), admin, true);
            assertThat(invalid.statusCode()).isEqualTo(400);
            assertThat(invalid.body()).contains("INVALID_REQUEST", "/rules/0/max", "/rules/1/pattern");
            HttpResponse<String> unknownType = api.send("PUT", assetPath + "/quality-rules",
                    body(Map.of("rules", List.of(rule("FRESHNESS", "age", Map.of())))), admin, true);
            assertThat(unknownType.body()).contains("/rules/0/type");
            assertThat(api.send("PUT", "/api/v2/workspaces/" + workspace + "/assets/" + java.util.UUID.randomUUID()
                    + "/quality-rules", body(Map.of("rules", List.of())), admin, true).body())
                    .contains("ASSET_NOT_FOUND");

            api.addMember(admin, workspace, api.createAccount(admin, "viewer", "viewer-password-1"), "VIEWER");
            Client viewer = api.signIn("viewer", "viewer-password-1");
            assertThat(api.send("PUT", assetPath + "/quality-rules", body(Map.of("rules", List.of())), viewer,
                    true).statusCode()).isEqualTo(403);
            assertThat(api.get(viewer, assetPath + "/quality-rules").statusCode()).isEqualTo(200);
            assertThat(api.get(viewer, assetPath + "/versions/1/profile").statusCode()).isEqualTo(200);
            HttpResponse<String> noVersion = api.get(viewer, assetPath + "/versions/9/profile");
            assertThat(noVersion.body()).contains("ASSET_VERSION_NOT_FOUND");
        }
    }

    @Test
    void aVersionUploadedOutsideIngestionHasNoProfile() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String assets = "/api/v2/workspaces/" + workspace + "/assets";
            String asset = field(api.post(admin, assets, V2Api.json(Map.of("name", "direct"))).body(), "assetId");
            HttpResponse<String> uploaded = api.upload(admin, assets + "/" + asset + "/versions?format=csv", PEOPLE,
                    Map.of());
            assertThat(uploaded.statusCode()).as(uploaded.body()).isEqualTo(201);

            HttpResponse<String> profile = api.get(admin, assets + "/" + asset + "/versions/1/profile");
            assertThat(profile.statusCode()).isEqualTo(404);
            assertThat(profile.body()).contains("QUALITY_PROFILE_NOT_FOUND");
            assertThat(api.get(admin, assets + "/" + asset + "/versions/1/quality-reports").body())
                    .isEqualTo("{\"items\":[]}");
        }
    }

    private static String body(Map<String, Object> fields) {
        return JSON.writeValueAsString(fields);
    }

    private static Map<String, Object> rule(String type, String column, Map<String, Object> parameters) {
        Map<String, Object> rule = new LinkedHashMap<>();
        rule.put("type", type);
        if (column != null) {
            rule.put("column", column);
        }
        rule.putAll(parameters);
        return rule;
    }

    private static String requestPath(String workspace, String request) {
        return "/api/v2/workspaces/" + workspace + "/ingestion-requests/" + request;
    }

    private static String field(String json, String name) {
        return V2Api.field(json, name);
    }

    private static boolean failsWithDatabaseError(Runnable statement) {
        try {
            statement.run();
            return false;
        } catch (org.springframework.dao.DataAccessException e) {
            return true;
        }
    }
}
