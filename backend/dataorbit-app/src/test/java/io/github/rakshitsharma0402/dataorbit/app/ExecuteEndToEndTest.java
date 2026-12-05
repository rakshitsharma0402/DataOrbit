package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

import io.github.rakshitsharma0402.dataorbit.status.JobCommands;
import io.github.rakshitsharma0402.dataorbit.status.JobState;
import io.github.rakshitsharma0402.dataorbit.status.ProcessingJob;
import io.github.rakshitsharma0402.dataorbit.status.RetentionTier;
import io.github.rakshitsharma0402.dataorbit.status.UploadCommands;

/**
 * Execute over HTTP against real PostgreSQL and a real storage root: the valid and invalid
 * end-to-end backend paths, and deterministic 404 and 409 (Milestone 5 acceptance evidence).
 */
class ExecuteEndToEndTest {

    private static final byte[] VALID = "id,name,amount\n1,Ada,12.50\n2,Grace,7.25\n".getBytes(StandardCharsets.UTF_8);
    private static final byte[] INVALID = "id,name\n1,\"unterminated\n".getBytes(StandardCharsets.UTF_8);
    private static final Pattern JOB_ID = Pattern.compile("\"jobId\":\"([0-9a-f-]{36})\"");

    @Test
    void aValidFileIsStoredInItsTierWithMatchingBytes() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("sales.csv", VALID);

            HttpResponse<String> response = api.execute(id.toString());

            assertThat(response.statusCode()).isEqualTo(200);
            UUID jobId = jobId(response.body());
            assertThat(response.body()).isEqualTo(
                    "{\"jobId\":\"" + jobId + "\",\"datasetId\":\"" + id + "\",\"state\":\"COMPLETED\"}");
            ProcessingJob job = api.app.getBean(JobCommands.class).find(jobId).orElseThrow();
            assertThat(job.state()).isEqualTo(JobState.COMPLETED);
            assertThat(job.provenance().tier()).isEqualTo(RetentionTier.HOT);
            assertThat(job.provenance().sizeBytes()).isEqualTo(VALID.length);
            assertThat(dataset(api, id)).isEqualTo("STORED|HOT|hot/" + id + "/" + id + ".csv");
            Path stored = api.root.resolve("hot/" + id + "/" + id + ".csv");
            assertThat(sha256(Files.readAllBytes(stored))).isEqualTo(sha256(VALID));
            assertThat(Files.exists(stagedFile(api, id))).as("staging is kept until maintenance").isTrue();
            assertThat(jobEvents(api, jobId)).containsExactly(
                    "JOB_CLAIMED", "JOB_VALIDATING", "JOB_CLASSIFYING", "JOB_STORING", "JOB_COMPLETED");
            assertThat(tasks(api, id)).containsExactly("STAGING_CLEANUP|PENDING");
        }
    }

    @Test
    void theRecordedThresholdsChooseTheTier() throws Exception {
        try (UploadApi api = UploadApi.start("--dataorbit.classification.hot-max-bytes=10",
                "--dataorbit.classification.warm-max-bytes=20")) {
            UUID id = api.staged("sales.csv", VALID);

            assertThat(api.execute(id.toString()).statusCode()).isEqualTo(200);

            assertThat(dataset(api, id)).startsWith("STORED|COLD|cold/");
        }
    }

    @Test
    void anInvalidFileIsQuarantinedAndTheJobCompletes() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("broken.csv", INVALID);

            HttpResponse<String> response = api.execute(id.toString());

            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).contains("\"state\":\"COMPLETED\"");
            UUID jobId = jobId(response.body());
            assertThat(dataset(api, id)).isEqualTo("QUARANTINED|null|quarantine/" + id + "/" + id + ".csv");
            Path quarantined = api.root.resolve("quarantine/" + id + "/" + id + ".csv");
            assertThat(Files.readAllBytes(quarantined)).isEqualTo(INVALID);
            OffsetDateTime finished = api.app.getBean(JdbcClient.class)
                    .sql("SELECT finished_at FROM processing_jobs WHERE job_id = :id").param("id", jobId)
                    .query(OffsetDateTime.class).single();
            OffsetDateTime expiry = api.app.getBean(JdbcClient.class)
                    .sql("SELECT quarantine_expires_at FROM datasets WHERE dataset_id = :id").param("id", id)
                    .query(OffsetDateTime.class).single();
            assertThat(Duration.between(finished, expiry)).isEqualTo(Duration.ofDays(7));
            assertThat(jobEvents(api, jobId)).containsExactly(
                    "JOB_CLAIMED", "JOB_VALIDATING", "JOB_QUARANTINING", "JOB_COMPLETED");
            assertThat(tasks(api, id)).containsExactly("QUARANTINE_EXPIRY|PENDING", "STAGING_CLEANUP|PENDING");
        }
    }

    @Test
    void executeOnAnUnknownDatasetIs404AndAMalformedIdIs400() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID unknown = UUID.randomUUID();

            HttpResponse<String> notFound = api.execute(unknown.toString());
            HttpResponse<String> malformed = api.execute("not-a-uuid");

            assertThat(notFound.statusCode()).isEqualTo(404);
            assertThat(notFound.body()).contains("\"code\":\"DATASET_NOT_FOUND\"");
            assertThat(malformed.statusCode()).isEqualTo(400);
            assertThat(malformed.body()).contains("\"code\":\"INVALID_REQUEST\"");
        }
    }

    @Test
    void executeBeforeTheUploadIsStagedIs409() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.initialize("sales.csv", VALID.length);

            HttpResponse<String> response = api.execute(id.toString());

            assertThat(response.statusCode()).isEqualTo(409);
            assertThat(response.body()).isEqualTo("{\"code\":\"PROCESSING_CONFLICT\",\"message\":"
                    + "\"The dataset cannot be processed now. Check its status before trying again.\","
                    + "\"datasetId\":\"" + id + "\"}");
            assertThat(jobCount(api)).isZero();
        }
    }

    @Test
    void aSecondExecuteAfterCompletionIs409AndChangesNothing() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("sales.csv", VALID);
            assertThat(api.execute(id.toString()).statusCode()).isEqualTo(200);

            HttpResponse<String> again = api.execute(id.toString());

            assertThat(again.statusCode()).isEqualTo(409);
            assertThat(again.body()).contains("\"code\":\"PROCESSING_CONFLICT\"");
            assertThat(jobCount(api)).isEqualTo(1);
            assertThat(dataset(api, id)).startsWith("STORED|HOT|");
        }
    }

    @Test
    void job01_concurrentExecuteCallsRunExactlyOneJob() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("sales.csv", VALID);
            int contenders = 8;
            CountDownLatch go = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(contenders);
            List<Future<HttpResponse<String>>> responses = new ArrayList<>();
            try {
                for (int i = 0; i < contenders; i++) {
                    responses.add(pool.submit(() -> {
                        go.await();
                        return api.execute(id.toString());
                    }));
                }
                go.countDown();
                List<Integer> codes = new ArrayList<>();
                for (Future<HttpResponse<String>> response : responses) {
                    codes.add(response.get(60, TimeUnit.SECONDS).statusCode());
                }

                assertThat(codes).filteredOn(code -> code == 200).hasSize(1);
                assertThat(codes).filteredOn(code -> code == 409).hasSize(contenders - 1);
                assertThat(jobCount(api)).isEqualTo(1);
                assertThat(dataset(api, id)).startsWith("STORED|HOT|");
            } finally {
                pool.shutdownNow();
            }
        }
    }

    private static UUID jobId(String json) {
        Matcher matcher = JOB_ID.matcher(json);
        assertThat(matcher.find()).as("jobId in %s", json).isTrue();
        return UUID.fromString(matcher.group(1));
    }

    private static String dataset(UploadApi api, UUID id) {
        return api.app.getBean(JdbcClient.class)
                .sql("SELECT disposition || '|' || coalesce(storage_tier, 'null') || '|' || coalesce(retained_object_key, 'null')"
                        + " FROM datasets WHERE dataset_id = :id")
                .param("id", id).query(String.class).single();
    }

    private static Path stagedFile(UploadApi api, UUID id) {
        return api.root.resolve(api.app.getBean(UploadCommands.class).find(id).orElseThrow().staged().location().objectKey());
    }

    private static List<String> jobEvents(UploadApi api, UUID jobId) {
        return api.app.getBean(JdbcClient.class)
                .sql("SELECT event_type FROM processing_events WHERE job_id = :id ORDER BY event_sequence")
                .param("id", jobId).query(String.class).list();
    }

    private static List<String> tasks(UploadApi api, UUID id) {
        return api.app.getBean(JdbcClient.class)
                .sql("SELECT task_type || '|' || state FROM maintenance_tasks WHERE dataset_id = :id ORDER BY task_type")
                .param("id", id).query(String.class).list();
    }

    private static long jobCount(UploadApi api) {
        return api.app.getBean(JdbcClient.class).sql("SELECT count(*) FROM processing_jobs").query(Long.class).single();
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
