package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import io.github.rakshitsharma0402.dataorbit.status.UploadCommands;

/**
 * The read endpoints and download over HTTP against real PostgreSQL and a real storage root
 * (handbook chapters 12 and 15; API-02).
 */
class StatusEndpointsTest {

    private static final byte[] VALID = "id,name,amount\n1,Ada,12.50\n2,Grace,7.25\n".getBytes(StandardCharsets.UTF_8);
    private static final byte[] INVALID = "id,name\n1,\"unterminated\n".getBytes(StandardCharsets.UTF_8);
    private static final Pattern JOB_ID = Pattern.compile("\"jobId\":\"([0-9a-f-]{36})\"");

    @Test
    void statusBeforeAnyJobShowsTheUploadStateOnly() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.initialize("sales.csv", VALID.length);

            HttpResponse<String> response = api.get("/api/v1/datasets/" + id + "/status");

            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).isEqualTo("{\"datasetId\":\"" + id + "\",\"uploadState\":\"INITIALIZED\","
                    + "\"disposition\":\"NONE\",\"jobId\":null,\"jobState\":null,\"storageTier\":null,"
                    + "\"currentStep\":null,\"lastError\":null,\"cleanupPending\":false}");
        }
    }

    @Test
    void statusAfterAStoredResultShowsTheTierAndPendingCleanup() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("sales.csv", VALID);
            UUID jobId = jobId(api.execute(id.toString()).body());

            String body = api.get("/api/v1/datasets/" + id + "/status").body();

            assertThat(body).isEqualTo("{\"datasetId\":\"" + id + "\",\"uploadState\":\"STAGED\","
                    + "\"disposition\":\"STORED\",\"jobId\":\"" + jobId + "\",\"jobState\":\"COMPLETED\","
                    + "\"storageTier\":\"HOT\",\"currentStep\":\"Processing completed\",\"lastError\":null,"
                    + "\"cleanupPending\":true}");
        }
    }

    @Test
    void statusAfterAQuarantineShowsTheDispositionWithoutATier() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("broken.csv", INVALID);
            api.execute(id.toString());

            String body = api.get("/api/v1/datasets/" + id + "/status").body();

            assertThat(body).contains("\"disposition\":\"QUARANTINED\"", "\"jobState\":\"COMPLETED\"",
                    "\"storageTier\":null", "\"lastError\":null");
        }
    }

    @Test
    void statusAfterAnOperationalFailureShowsTheSafeDiagnostic() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("sales.csv", VALID);
            Files.delete(stagedFile(api, id));

            assertThat(api.execute(id.toString()).body()).contains("\"state\":\"FAILED\"");
            String body = api.get("/api/v1/datasets/" + id + "/status").body();

            assertThat(body).contains("\"disposition\":\"NONE\"", "\"jobState\":\"FAILED\"",
                    "\"currentStep\":\"Processing failed\"",
                    "\"lastError\":\"The staged file could not be read for validation.\"", "\"cleanupPending\":false");
            assertThat(body).doesNotContain(api.root.toString());
        }
    }

    @Test
    void theInventoryIsNewestFirstWithBoundedPages() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            List<UUID> ids = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                ids.add(api.initialize("file" + i + ".csv", 10));
                Thread.sleep(5);
            }

            String first = api.get("/api/v1/datasets?page=0&size=2").body();
            String second = api.get("/api/v1/datasets?page=1&size=2").body();

            assertThat(datasetIds(first)).containsExactly(ids.get(2), ids.get(1));
            assertThat(first).endsWith("\"page\":0,\"size\":2,\"totalItems\":3,\"totalPages\":2}");
            assertThat(datasetIds(second)).containsExactly(ids.get(0));
            assertThat(api.get("/api/v1/datasets").body()).contains("\"page\":0,\"size\":20,\"totalItems\":3");
            for (String bad : List.of("size=0", "size=101", "page=-1", "page=x", "size=2.5")) {
                HttpResponse<String> response = api.get("/api/v1/datasets?" + bad);
                assertThat(response.statusCode()).as(bad).isEqualTo(400);
                assertThat(response.body()).contains("\"code\":\"INVALID_REQUEST\"");
            }
        }
    }

    @Test
    void datasetDetailsShowCommittedFactsButNoStorageReference() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("Sales Q4.csv", VALID);
            api.execute(id.toString());

            HttpResponse<String> response = api.get("/api/v1/datasets/" + id);

            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).contains("\"datasetId\":\"" + id + "\"", "\"originalFilename\":\"Sales Q4.csv\"",
                    "\"safeFilename\":\"Sales Q4.csv\"", "\"sizeBytes\":" + VALID.length, "\"uploadState\":\"STAGED\"",
                    "\"disposition\":\"STORED\"", "\"storageTier\":\"HOT\"", "\"quarantineExpiresAt\":null");
            assertThat(response.body()).matches(".*\"createdAt\":\"\\d{4}-\\d\\d-\\d\\dT[^\"]+Z\".*");
            assertThat(response.body()).doesNotContain("hot/", "staging/", "objectKey", api.root.toString());
            assertThat(api.get("/api/v1/datasets/" + UUID.randomUUID()).statusCode()).isEqualTo(404);
            assertThat(api.get("/api/v1/datasets/not-a-uuid").statusCode()).isEqualTo(400);
        }
    }

    @Test
    void jobHistoryShowsEachAttemptWithItsProvenanceButNotItsOwner() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("sales.csv", VALID);
            UUID jobId = jobId(api.execute(id.toString()).body());

            HttpResponse<String> response = api.get("/api/v1/datasets/" + id + "/jobs");

            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).startsWith("{\"items\":[{\"jobId\":\"" + jobId + "\",\"datasetId\":\"" + id
                    + "\",\"state\":\"COMPLETED\",\"storageTier\":\"HOT\",\"classifiedSizeBytes\":" + VALID.length);
            assertThat(response.body()).contains("\"diagnostic\":null").doesNotContain("owner");
            assertThat(response.body()).endsWith("\"page\":0,\"size\":20,\"totalItems\":1,\"totalPages\":1}");
            assertThat(api.get("/api/v1/datasets/" + UUID.randomUUID() + "/jobs").statusCode()).isEqualTo(404);
        }
    }

    @Test
    void eventHistoryIsInCommitOrderWithPayloadsAsJsonAndPaged() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("sales.csv", VALID);
            api.execute(id.toString());

            String all = api.get("/api/v1/datasets/" + id + "/events").body();
            String page = api.get("/api/v1/datasets/" + id + "/events?page=2&size=3").body();

            assertThat(types(all)).containsExactly("DATASET_INITIALIZED", "UPLOAD_CLAIMED", "UPLOAD_STAGED",
                    "JOB_CLAIMED", "JOB_VALIDATING", "JOB_CLASSIFYING", "JOB_STORING", "JOB_COMPLETED");
            assertThat(all).contains("\"payload\":{\"declaredSizeBytes\": " + VALID.length + "}");
            assertThat(all).contains("\"jobId\":null");
            assertThat(types(page)).containsExactly("JOB_STORING", "JOB_COMPLETED");
            assertThat(page).endsWith("\"page\":2,\"size\":3,\"totalItems\":8,\"totalPages\":3}");
            assertThat(api.get("/api/v1/datasets/" + UUID.randomUUID() + "/events").statusCode()).isEqualTo(404);
        }
    }

    @Test
    void api02_aStoredDatasetDownloadsAsItsExactBytes() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("Sales Q4.csv", VALID);
            api.execute(id.toString());

            HttpResponse<byte[]> response = api.getBytes("/api/v1/datasets/" + id + "/download");

            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).isEqualTo(VALID);
            assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(v -> assertThat(v).startsWith("text/csv"));
            assertThat(response.headers().firstValueAsLong("Content-Length")).hasValue(VALID.length);
            assertThat(response.headers().firstValue("Content-Disposition")).hasValueSatisfying(
                    v -> assertThat(v).startsWith("attachment; filename=").contains("Sales"));
        }
    }

    @Test
    void api02_onlyAStoredDatasetCanBeDownloaded() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID unprocessed = api.staged("sales.csv", VALID);
            UUID quarantined = api.staged("broken.csv", INVALID);
            api.execute(quarantined.toString());

            for (UUID id : List.of(unprocessed, quarantined)) {
                HttpResponse<String> response = api.get("/api/v1/datasets/" + id + "/download");
                assertThat(response.statusCode()).isEqualTo(409);
                assertThat(response.body()).isEqualTo("{\"code\":\"DATASET_NOT_DOWNLOADABLE\","
                        + "\"message\":\"Only a stored valid dataset can be downloaded.\",\"datasetId\":\"" + id + "\"}");
            }
            assertThat(api.get("/api/v1/datasets/" + UUID.randomUUID() + "/download").statusCode()).isEqualTo(404);
        }
    }

    @Test
    void api02_aRetainedObjectThatNoLongerMatchesItsRecordIsNotServed() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("sales.csv", VALID);
            api.execute(id.toString());
            Files.write(api.root.resolve("hot/" + id + "/" + id + ".csv"), "tampered".getBytes(StandardCharsets.UTF_8));

            HttpResponse<String> response = api.get("/api/v1/datasets/" + id + "/download");

            assertThat(response.statusCode()).isEqualTo(500);
            assertThat(response.body()).isEqualTo("{\"code\":\"INTERNAL_ERROR\",\"message\":\"An unexpected error occurred.\"}");
        }
    }

    private static UUID jobId(String json) {
        Matcher matcher = JOB_ID.matcher(json);
        assertThat(matcher.find()).as("jobId in %s", json).isTrue();
        return UUID.fromString(matcher.group(1));
    }

    private static List<UUID> datasetIds(String json) {
        List<UUID> ids = new ArrayList<>();
        Matcher matcher = Pattern.compile("\"datasetId\":\"([0-9a-f-]{36})\"").matcher(json);
        while (matcher.find()) {
            ids.add(UUID.fromString(matcher.group(1)));
        }
        return ids;
    }

    private static List<String> types(String json) {
        List<String> types = new ArrayList<>();
        Matcher matcher = Pattern.compile("\"type\":\"([A-Z_]+)\"").matcher(json);
        while (matcher.find()) {
            types.add(matcher.group(1));
        }
        return types;
    }

    private static Path stagedFile(UploadApi api, UUID id) {
        return api.root.resolve(api.app.getBean(UploadCommands.class).find(id).orElseThrow().staged().location().objectKey());
    }
}
