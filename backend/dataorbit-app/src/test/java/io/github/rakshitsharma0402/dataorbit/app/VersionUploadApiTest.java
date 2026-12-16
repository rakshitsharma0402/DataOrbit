package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.HexFormat;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Uploading versions through {@code /api/v2} on the real application (#104): each format is checked,
 * its schema registered once per fingerprint, a change between versions recorded with an event,
 * and content that is invalid, too large or not what its checksum says leaves no version and no bytes.
 */
class VersionUploadApiTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static V2Api api;
    private static V2Api.Client admin;
    private static String workspace;

    @BeforeAll
    static void start() throws Exception {
        api = V2Api.start("--dataorbit.ingestion.upload.max-bytes=100000");
        admin = api.admin();
        workspace = api.defaultWorkspace();
    }

    @AfterAll
    static void stop() throws Exception {
        api.close();
    }

    @Test
    void aSemicolonCsvWithCommentLinesBecomesAVersionWithItsSchema() throws Exception {
        String assetId = createAsset("Semicolon orders");
        byte[] csv = "# exported 2026-12-12\n# by the shop\nid;amount;note\n1;9.50;first\n2;3.25;\n"
                .getBytes(StandardCharsets.UTF_8);

        HttpResponse<String> created = upload(assetId, "format=csv&delimiter=%3B&comments=hash", csv,
                Map.of("X-Content-SHA256", sha256(csv)));
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        JsonNode version = JSON.readTree(created.body());
        assertThat(version.get("versionNumber").asInt()).isEqualTo(1);
        assertThat(version.get("formatId").asString()).isEqualTo("csv");
        assertThat(version.get("formatOptions").get("delimiter").asString()).isEqualTo(";");
        assertThat(version.get("formatOptions").get("comments").asString()).isEqualTo("hash");
        assertThat(version.get("sizeBytes").asLong()).isEqualTo(csv.length);
        assertThat(version.get("sha256").asString()).isEqualTo(sha256(csv));
        assertThat(version.get("tier").asString()).isEqualTo("HOT");
        assertThat(created.headers().firstValue("Location")).hasValue(assets() + "/" + assetId + "/versions/1");

        JsonNode schema = JSON.readTree(api.get(admin, assets() + "/" + assetId + "/versions/1/schema").body());
        assertThat(schema.get("formatId").asString()).isEqualTo("csv");
        assertThat(schema.get("fields").toString()).isEqualTo(
                "[{\"name\":\"id\",\"type\":\"INTEGER\",\"nullable\":false},"
                        + "{\"name\":\"amount\",\"type\":\"NUMBER\",\"nullable\":false},"
                        + "{\"name\":\"note\",\"type\":\"STRING\",\"nullable\":true}]");
        assertThat(schema.get("change").isNull()).isTrue();

        HttpResponse<String> content = api.get(admin, assets() + "/" + assetId + "/versions/1/content");
        assertThat(content.body()).isEqualTo(new String(csv, StandardCharsets.UTF_8));
    }

    @Test
    void theSameSchemaIsStoredOnceAndAChangeIsRecordedWithAnEvent() throws Exception {
        String assetId = createAsset("Changing readings");
        assertThat(upload(assetId, "format=csv", bytes("station,celsius\na,1\nb,2\n"), Map.of()).statusCode())
                .isEqualTo(201);
        assertThat(upload(assetId, "format=csv", bytes("station,celsius\nc,3\n"), Map.of()).statusCode())
                .isEqualTo(201);
        assertThat(api.jdbc().sql("""
                SELECT count(DISTINCT schema_id) FROM catalog_asset_versions WHERE asset_id = ?::uuid
                """).param(assetId).query(Long.class).single()).isEqualTo(1);
        assertThat(JSON.readTree(api.get(admin, assets() + "/" + assetId + "/versions/2/schema").body())
                .get("change").isNull()).isTrue();

        long changedEvents = changedEvents();
        HttpResponse<String> third = upload(assetId, "format=csv",
                bytes("station,celsius,humidity\nd,4.5,80\ne,,81\n"), Map.of());
        assertThat(third.statusCode()).as(third.body()).isEqualTo(201);

        JsonNode change = JSON.readTree(api.get(admin, assets() + "/" + assetId + "/versions/3/schema").body())
                .get("change");
        assertThat(change.get("fromVersionNumber").asInt()).isEqualTo(2);
        assertThat(change.get("added").toString())
                .isEqualTo("[{\"name\":\"humidity\",\"type\":\"INTEGER\",\"nullable\":false}]");
        assertThat(change.get("removed").toString()).isEqualTo("[]");
        assertThat(change.get("retyped").toString())
                .isEqualTo("[{\"name\":\"celsius\",\"from\":\"INTEGER\",\"to\":\"NUMBER\"}]");
        assertThat(change.get("nullability").toString())
                .isEqualTo("[{\"name\":\"celsius\",\"from\":false,\"to\":true}]");
        assertThat(changedEvents()).isEqualTo(changedEvents + 1);
        assertThat(api.jdbc().sql("SELECT count(*) FROM formats_schema_changes WHERE asset_id = ?::uuid")
                .param(assetId).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void jsonJsonLinesAndParquetVersionsAreAccepted() throws Exception {
        String assetId = createAsset("Mixed formats");
        HttpResponse<String> json = upload(assetId, "format=json",
                bytes("[{\"id\":1,\"name\":\"a\"},{\"id\":2,\"name\":null}]"), Map.of());
        assertThat(json.statusCode()).as(json.body()).isEqualTo(201);
        HttpResponse<String> jsonl = upload(assetId, "format=jsonl",
                bytes("{\"id\":1,\"ok\":true}\n{\"id\":2,\"ok\":false}\n"), Map.of());
        assertThat(jsonl.statusCode()).as(jsonl.body()).isEqualTo(201);
        HttpResponse<String> parquet = upload(assetId, "format=parquet", parquet(), Map.of());
        assertThat(parquet.statusCode()).as(parquet.body()).isEqualTo(201);

        assertThat(JSON.readTree(api.get(admin, assets() + "/" + assetId + "/versions/1/schema").body())
                .get("fields").toString()).isEqualTo("[{\"name\":\"id\",\"type\":\"INTEGER\",\"nullable\":false},"
                        + "{\"name\":\"name\",\"type\":\"STRING\",\"nullable\":true}]");
        JsonNode third = JSON.readTree(api.get(admin, assets() + "/" + assetId + "/versions/3/schema").body());
        assertThat(third.get("formatId").asString()).isEqualTo("parquet");
        assertThat(third.get("fields").get(0).get("name").asString()).isEqualTo("id");
        assertThat(third.get("change").get("fromVersionNumber").asInt()).isEqualTo(2);
    }

    @Test
    void invalidContentIsRejectedWithItsIssuesAndLeavesNothingBehind() throws Exception {
        String assetId = createAsset("Broken rows");
        long objectsBefore = storedObjects();
        HttpResponse<String> invalid = upload(assetId, "format=csv", bytes("a,b\n1,2\n3\n"), Map.of());
        assertThat(invalid.statusCode()).isEqualTo(422);
        JsonNode problem = JSON.readTree(invalid.body());
        assertThat(problem.get("code").asString()).isEqualTo("CONTENT_INVALID");
        assertThat(problem.get("issues").get(0).get("code").asString()).isEqualTo("INCONSISTENT_COLUMNS");
        assertThat(problem.get("issues").get(0).get("line").asLong()).isEqualTo(3);
        assertThat(problem.get("issuesTruncated").asBoolean()).isFalse();
        assertThat(invalid.body()).doesNotContain("3\\n");

        HttpResponse<String> badJson = upload(assetId, "format=jsonl", bytes("{\"a\":1}\n{\"a\":\n"), Map.of());
        assertThat(badJson.statusCode()).isEqualTo(422);
        HttpResponse<String> notParquet = upload(assetId, "format=parquet", bytes("a,b\n1,2\n"), Map.of());
        assertThat(notParquet.statusCode()).isEqualTo(422);

        assertThat(versions(assetId)).isZero();
        assertThat(storedObjects()).isEqualTo(objectsBefore);
    }

    @Test
    void checksumSizeFormatAndOptionsAreChecked() throws Exception {
        String assetId = createAsset("Checked uploads");
        byte[] csv = bytes("x\n1\n");
        long objectsBefore = storedObjects();

        HttpResponse<String> mismatch = upload(assetId, "format=csv", csv, Map.of("X-Content-SHA256", "0".repeat(64)));
        assertThat(mismatch.statusCode()).isEqualTo(422);
        assertThat(mismatch.body()).contains("CONTENT_CHECKSUM_MISMATCH");

        HttpResponse<String> badHeader = upload(assetId, "format=csv", csv, Map.of("X-Content-SHA256", "abc"));
        assertThat(badHeader.statusCode()).isEqualTo(400);

        HttpResponse<String> unknown = upload(assetId, "format=xlsx", csv, Map.of());
        assertThat(unknown.statusCode()).isEqualTo(400);
        assertThat(unknown.body()).contains("FORMAT_NOT_SUPPORTED");

        HttpResponse<String> badDelimiter = upload(assetId, "format=csv&delimiter=x", csv, Map.of());
        assertThat(badDelimiter.statusCode()).isEqualTo(400);

        HttpResponse<String> unknownParameter = upload(assetId, "format=csv&colour=red", csv, Map.of());
        assertThat(unknownParameter.statusCode()).isEqualTo(400);

        HttpResponse<String> tooLarge = upload(assetId, "format=csv", new byte[100_001], Map.of());
        assertThat(tooLarge.statusCode()).isEqualTo(413);
        assertThat(tooLarge.body()).contains("CONTENT_TOO_LARGE");

        HttpResponse<String> missingAsset = upload("00000000-0000-4000-8000-000000000000", "format=csv", csv, Map.of());
        assertThat(missingAsset.statusCode()).isEqualTo(404);

        assertThat(versions(assetId)).isZero();
        assertThat(storedObjects()).isEqualTo(objectsBefore);
    }

    private static HttpResponse<String> upload(String assetId, String query, byte[] body, Map<String, String> headers)
            throws Exception {
        return api.upload(admin, assets() + "/" + assetId + "/versions?" + query, body, headers);
    }

    private static String createAsset(String name) throws Exception {
        HttpResponse<String> created = api.post(admin, assets(), V2Api.json(Map.of("name", name)));
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        return V2Api.field(created.body(), "assetId");
    }

    private static String assets() {
        return "/api/v2/workspaces/" + workspace + "/assets";
    }

    private static long versions(String assetId) {
        return api.jdbc().sql("SELECT count(*) FROM catalog_asset_versions WHERE asset_id = ?::uuid")
                .param(assetId).query(Long.class).single();
    }

    private static long changedEvents() {
        return api.jdbc().sql("SELECT count(*) FROM platform_outbox WHERE event_type = 'formats.schema.changed'")
                .query(Long.class).single();
    }

    private static long storedObjects() throws Exception {
        Path workspaces = api.root.resolve("workspaces");
        if (!Files.exists(workspaces)) {
            return 0;
        }
        try (Stream<Path> files = Files.walk(workspaces)) {
            return files.filter(Files::isRegularFile).count();
        }
    }

    private static byte[] parquet() throws Exception {
        Path directory = Files.createTempDirectory("dataorbit-parquet");
        Path file = directory.resolve("v.parquet");
        try (Connection connection = DriverManager.getConnection("jdbc:duckdb:");
                Statement statement = connection.createStatement()) {
            statement.execute("COPY (SELECT i::BIGINT AS id, 'n' || i AS label FROM range(100) t(i)) TO '"
                    + file + "' (FORMAT parquet)");
        }
        try {
            return Files.readAllBytes(file);
        } finally {
            Files.deleteIfExists(file);
            Files.deleteIfExists(directory);
        }
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
