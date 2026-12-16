package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.app.LiveUpdatesTest.Socket;
import io.github.rakshitsharma0402.dataorbit.app.V2Api.Client;
import io.github.rakshitsharma0402.dataorbit.execution.application.DefaultMaintenanceTasks;
import io.github.rakshitsharma0402.dataorbit.execution.application.JobEngine;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.IngestionSettings;
import io.github.rakshitsharma0402.dataorbit.ingestion.application.IngestionRepository;
import io.github.rakshitsharma0402.dataorbit.ingestion.application.UploadRecovery;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.storage.api.IngestionUploadObject;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Live progress over the WebSocket and the confirmed review actions for jobs, uploads and maintenance
 * tasks (#110, closing V1 limitations L8, L10 and L11). Every action re-checks the evidence first and
 * is recorded as an event.
 */
class ReviewAndProgressTest {

    private static final byte[] VALID = "id,name\n1,Ada\n2,Grace\n".getBytes(StandardCharsets.UTF_8);
    /** Same length as {@link #VALID}, still valid CSV, different bytes. */
    private static final byte[] CHANGED = "id,name\n1,Bob\n2,Grace\n".getBytes(StandardCharsets.UTF_8);
    private static final Pattern PERCENT = Pattern.compile("\"percent\":(\\d+)");

    @Test
    void measuredProgressReachesSubscribersAndIsNeverStored() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            Socket socket = LiveUpdatesTest.connect(api, admin, V2Api.ORIGIN);
            socket.send("{\"type\":\"subscribe\",\"workspaceId\":\"" + workspace + "\",\"topics\":[\"jobs\"]}");
            assertThat(socket.next()).contains("\"type\":\"subscribed\"");

            IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "people.csv"), VALID);

            List<String> progress = new ArrayList<>();
            String message;
            do {
                message = socket.next();
                if (message.contains("\"type\":\"progress\"")) {
                    progress.add(message);
                }
            } while (!message.contains("execution.job.succeeded"));
            assertThat(progress).isNotEmpty().allSatisfy(p -> assertThat(p).contains("\"workspaceId\":\"" + workspace + "\""));
            // Each byte pass reports its measured share; step changes carry no percentage.
            assertThat(progress).anySatisfy(p -> assertThat(p).contains("\"step\":\"VALIDATING\"", "\"percent\":100"));
            // CSV is validated, profiled and checked against the quality rules in one pass.
            assertThat(progress).noneSatisfy(p -> assertThat(p).contains("\"step\":\"EVALUATING_QUALITY\""));
            assertThat(progress).anySatisfy(p -> assertThat(p).contains("\"step\":\"STORING\"", "\"percent\":100"));
            assertThat(progress).anySatisfy(p -> assertThat(p).contains("\"step\":\"CLASSIFYING\"").doesNotContain("percent"));
            for (String p : progress) {
                Matcher percent = PERCENT.matcher(p);
                if (percent.find()) {
                    assertThat(Integer.parseInt(percent.group(1))).isBetween(0, 100);
                }
            }
            assertThat(api.jdbc().sql("SELECT count(*) FROM platform_outbox WHERE event_type LIKE '%progress%'")
                    .query(Long.class).single()).isZero();
            socket.close();
        }
    }

    @Test
    void aJobThatNeedsReviewRunsAgainOnlyOnceItsEvidenceIsClean() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String base = "/api/v2/workspaces/" + workspace;
            String request = staged(api, admin, workspace, "people.csv");
            String job = V2Api.field(api.post(admin, base + "/ingestion-requests/" + request + "/submit", null).body(), "jobId");
            Path staged = api.root.resolve(stagedKey(api, request));
            // The staged bytes change behind the job's back: the copy does not match, the job needs review.
            Files.write(staged, CHANGED);
            api.app.getBean(JobEngine.class).runAvailable();
            assertThat(api.get(admin, base + "/jobs/" + job).body()).contains("\"state\":\"RECOVERY_REQUIRED\"");

            api.addMember(admin, workspace, api.createAccount(admin, "member", "member-password-1"), "MEMBER");
            Client member = api.signIn("member", "member-password-1");
            assertThat(review(api, member, base + "/jobs/" + job, "RETRY").statusCode()).isEqualTo(403);
            assertThat(review(api, admin, base + "/jobs/" + job, "REPAIR").body()).contains("INVALID_REQUEST", "action");

            HttpResponse<String> refused = review(api, admin, base + "/jobs/" + job, "RETRY");
            assertThat(refused.statusCode()).isEqualTo(409);
            assertThat(refused.body()).contains("JOB_NOT_REVIEWABLE");
            assertThat(api.get(admin, base + "/jobs/" + job).body()).contains("\"state\":\"RECOVERY_REQUIRED\"");

            Files.write(staged, VALID);
            HttpResponse<String> retried = review(api, admin, base + "/jobs/" + job, "RETRY");
            assertThat(retried.statusCode()).as(retried.body()).isEqualTo(200);
            assertThat(retried.body()).contains("\"state\":\"QUEUED\"");
            api.app.getBean(JobEngine.class).runAvailable();
            assertThat(api.get(admin, base + "/jobs/" + job).body()).contains("\"state\":\"SUCCEEDED\"");
            assertThat(api.get(admin, base + "/ingestion-requests/" + request).body())
                    .contains("\"disposition\":\"REGISTERED\"");
            assertThat(eventTypes(api)).contains("execution.job.review-retried");
            assertThat(review(api, admin, base + "/jobs/" + job, "CLOSE").body()).contains("JOB_NOT_REVIEWABLE");
        }
    }

    @Test
    void closingAJobThatNeedsReviewFailsItAndKeepsTheBytes() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String base = "/api/v2/workspaces/" + workspace;
            String request = staged(api, admin, workspace, "people.csv");
            String job = V2Api.field(api.post(admin, base + "/ingestion-requests/" + request + "/submit", null).body(), "jobId");
            Path staged = api.root.resolve(stagedKey(api, request));
            Files.write(staged, CHANGED);
            api.app.getBean(JobEngine.class).runAvailable();

            HttpResponse<String> closed = review(api, admin, base + "/jobs/" + job, "CLOSE");
            assertThat(closed.statusCode()).as(closed.body()).isEqualTo(200);
            assertThat(closed.body()).contains("\"state\":\"FAILED\"");
            assertThat(staged).hasBinaryContent(CHANGED);
            assertThat(api.get(admin, base + "/jobs/" + job + "/events").body()).contains("JOB_REVIEW_CLOSED");
        }
    }

    @Test
    void anUploadThatNeedsReviewIsDiscardedOnlyWithMeasuredEvidence() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String base = "/api/v2/workspaces/" + workspace + "/ingestion-requests";
            String written = create(api, admin, workspace, "written.csv");
            String odd = create(api, admin, workspace, "odd.csv");
            UUID writtenAttempt = UUID.randomUUID();
            UUID oddAttempt = UUID.randomUUID();
            abandon(api, written, writtenAttempt);
            abandon(api, odd, oddAttempt);
            Path object = objectOf(api, workspace, written, writtenAttempt);
            Files.createDirectories(object.getParent());
            Files.write(object, VALID);
            // A directory where the attempt's object should be: evidence that cannot be measured.
            Files.createDirectories(objectOf(api, workspace, odd, oddAttempt));
            Files.write(objectOf(api, workspace, odd, oddAttempt).resolve("x"), VALID);
            recovery(api).recoverAbandonedUploads();
            assertThat(api.get(admin, base + "/" + written).body()).contains("\"uploadState\":\"RECOVERY_REQUIRED\"");

            assertThat(review(api, admin, base + "/" + written, "RETRY").body()).contains("action");
            HttpResponse<String> discarded = review(api, admin, base + "/" + written, "DISCARD_UPLOAD");
            assertThat(discarded.statusCode()).as(discarded.body()).isEqualTo(200);
            assertThat(discarded.body()).contains("\"uploadState\":\"INITIALIZED\"");
            assertThat(object).doesNotExist();
            assertThat(api.jdbc().sql("SELECT payload::text FROM platform_outbox WHERE event_type = 'ingestion.upload.review-discarded'")
                    .query(String.class).single()).contains("\"removedBytes\": " + VALID.length);
            assertThat(api.sendBytes(admin, "PUT", base + "/" + written + "/content", VALID, Map.of()).body())
                    .contains("\"uploadState\":\"STAGED\"");
            assertThat(review(api, admin, base + "/" + written, "DISCARD_UPLOAD").body()).contains("UPLOAD_CONFLICT");

            HttpResponse<String> uncertain = review(api, admin, base + "/" + odd, "DISCARD_UPLOAD");
            assertThat(uncertain.statusCode()).isEqualTo(409);
            assertThat(uncertain.body()).contains("UPLOAD_RECOVERY_REQUIRED");
            assertThat(objectOf(api, workspace, odd, oddAttempt).resolve("x")).exists();
            assertThat(api.get(admin, base + "/" + odd).body()).contains("\"uploadState\":\"RECOVERY_REQUIRED\"");
        }
    }

    @Test
    void blockedMaintenanceTasksAreRetriedWithFreshEvidenceOrClosedKeepingTheBytes() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String tasksPath = "/api/v2/workspaces/" + workspace + "/maintenance-tasks";
            DefaultMaintenanceTasks tasks = api.app.getBean(DefaultMaintenanceTasks.class);

            // Two registered files whose staged bytes change before cleanup: both cleanups block.
            String first = IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "a.csv"), VALID);
            String second = IngestionApiTest.ingest(api, admin, workspace, Map.of("originalFilename", "b.csv"), VALID);
            Path firstStaged = api.root.resolve(stagedKey(api, first));
            Path secondStaged = api.root.resolve(stagedKey(api, second));
            Files.write(firstStaged, CHANGED);
            Files.write(secondStaged, CHANGED);
            assertThat(tasks.runDue().blocked()).isEqualTo(2);

            String blocked = api.get(admin, tasksPath + "?state=BLOCKED").body();
            assertThat(blocked).contains("\"type\":\"STAGING_CLEANUP\"", "\"state\":\"BLOCKED\"").doesNotContain("workspaces/");
            String firstTask = taskOf(api, first);
            String secondTask = taskOf(api, second);

            HttpResponse<String> stillUncertain = review(api, admin, tasksPath + "/" + firstTask, "RETRY");
            assertThat(stillUncertain.statusCode()).isEqualTo(409);
            assertThat(stillUncertain.body()).contains("TASK_NOT_REVIEWABLE");
            assertThat(firstStaged).exists();

            Files.write(firstStaged, VALID);
            HttpResponse<String> retried = review(api, admin, tasksPath + "/" + firstTask, "RETRY");
            assertThat(retried.statusCode()).as(retried.body()).isEqualTo(200);
            assertThat(retried.body()).contains("\"state\":\"COMPLETED\"");
            assertThat(firstStaged).doesNotExist();

            HttpResponse<String> closed = review(api, admin, tasksPath + "/" + secondTask, "CLOSE");
            assertThat(closed.body()).contains("\"state\":\"CLOSED\"");
            assertThat(secondStaged).hasBinaryContent(CHANGED);
            assertThat(review(api, admin, tasksPath + "/" + secondTask, "CLOSE").body()).contains("TASK_NOT_REVIEWABLE");
            assertThat(review(api, admin, tasksPath + "/" + UUID.randomUUID(), "CLOSE").statusCode()).isEqualTo(404);

            List<String> events = api.jdbc().sql("""
                    SELECT event_type || ' ' || COALESCE(payload -> 'data' ->> 'result', '-') FROM platform_outbox
                    WHERE event_type LIKE 'execution.maintenance-task.%' ORDER BY event_sequence""")
                    .query(String.class).list();
            assertThat(events).containsExactly("execution.maintenance-task.review-retried BLOCKED",
                    "execution.maintenance-task.review-retried COMPLETED",
                    "execution.maintenance-task.review-closed -");
        }
    }

    private static HttpResponse<String> review(V2Api api, Client client, String path, String action) throws Exception {
        return api.post(client, path + "/review", V2Api.json(Map.of("action", action)));
    }

    private static String staged(V2Api api, Client admin, String workspace, String filename) throws Exception {
        String request = create(api, admin, workspace, filename);
        api.sendBytes(admin, "PUT", "/api/v2/workspaces/" + workspace + "/ingestion-requests/" + request + "/content",
                VALID, Map.of());
        return request;
    }

    private static String create(V2Api api, Client admin, String workspace, String filename) throws Exception {
        return V2Api.field(api.post(admin, "/api/v2/workspaces/" + workspace + "/ingestion-requests",
                V2Api.json(Map.of("connectorId", "file-upload", "originalFilename", filename))).body(), "requestId");
    }

    private static String stagedKey(V2Api api, String request) {
        return api.jdbc().sql("SELECT staged_object_key FROM ingestion_requests WHERE request_id = :id::uuid")
                .param("id", request).query(String.class).single();
    }

    private static String taskOf(V2Api api, String request) {
        return api.jdbc().sql("SELECT task_id::text FROM execution_maintenance_tasks WHERE subject_id = :id::uuid")
                .param("id", request).query(String.class).single();
    }

    private static void abandon(V2Api api, String request, UUID attempt) {
        api.jdbc().sql("UPDATE ingestion_requests SET upload_state = 'UPLOADING', upload_attempt_id = :attempt,"
                        + " upload_owner_run_id = :run WHERE request_id = :id::uuid")
                .param("attempt", attempt).param("run", UUID.randomUUID()).param("id", request).update();
    }

    private static Path objectOf(V2Api api, String workspace, String request, UUID attempt) {
        return api.root.resolve(new IngestionUploadObject(UUID.fromString(workspace), UUID.fromString(request), attempt)
                .objectKey());
    }

    private static List<String> eventTypes(V2Api api) {
        return api.jdbc().sql("SELECT event_type FROM platform_outbox ORDER BY event_sequence").query(String.class).list();
    }

    private static UploadRecovery recovery(V2Api api) {
        return new UploadRecovery(api.app.getBean(IngestionRepository.class), api.app.getBean(StorageService.class),
                api.app.getBean(DomainEventPublisher.class),
                new TransactionTemplate(api.app.getBean(PlatformTransactionManager.class)), Clock.systemUTC(),
                api.app.getBean(ApplicationRunId.class), api.app.getBean(IngestionSettings.class));
    }
}
