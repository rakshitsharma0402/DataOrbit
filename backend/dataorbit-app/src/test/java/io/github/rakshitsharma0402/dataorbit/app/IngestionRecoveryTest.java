package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.rakshitsharma0402.dataorbit.app.V2Api.Client;
import io.github.rakshitsharma0402.dataorbit.execution.api.AttemptKeys;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobQueries;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobView;
import io.github.rakshitsharma0402.dataorbit.execution.api.Reconciliation;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.IngestionSettings;
import io.github.rakshitsharma0402.dataorbit.ingestion.application.IngestionJobHandler;
import io.github.rakshitsharma0402.dataorbit.ingestion.application.IngestionRepository;
import io.github.rakshitsharma0402.dataorbit.ingestion.application.UploadRecovery;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.CorrelationId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import io.github.rakshitsharma0402.dataorbit.storage.api.AssetVersionObject;
import io.github.rakshitsharma0402.dataorbit.storage.api.IngestionUploadObject;
import io.github.rakshitsharma0402.dataorbit.storage.api.JobArtifactObject;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Recovery of v2 ingestion (#108): abandoned uploads at startup, the ingestion job's reconciliation of
 * an attempt whose owner is gone, and the V1 upload-state constraints carried over to
 * {@code ingestion_requests}. Nothing is removed that cannot be proven to be the attempt's own copy.
 */
class IngestionRecoveryTest {

    private static final byte[] VALID = "id,name\n1,Ada\n".getBytes(StandardCharsets.UTF_8);

    @Test
    void anAbandonedUploadIsReleasedWhenItFinalizedNothingAndKeptForReviewOtherwise() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String empty = create(api, admin, workspace, "empty.csv");
            String written = create(api, admin, workspace, "written.csv");
            UUID emptyAttempt = UUID.randomUUID();
            UUID writtenAttempt = UUID.randomUUID();
            UUID deadRun = UUID.randomUUID();
            abandon(api, empty, emptyAttempt, deadRun);
            abandon(api, written, writtenAttempt, deadRun);
            Path object = api.root.resolve(new IngestionUploadObject(UUID.fromString(workspace), UUID.fromString(written),
                    writtenAttempt).objectKey());
            Files.createDirectories(object.getParent());
            Files.write(object, VALID);

            UploadRecovery.Report report = recovery(api).recoverAbandonedUploads();

            assertThat(report).isEqualTo(new UploadRecovery.Report(1, 1));
            assertThat(state(api, empty)).isEqualTo("INITIALIZED");
            assertThat(state(api, written)).isEqualTo("RECOVERY_REQUIRED");
            assertThat(object).hasBinaryContent(VALID);
            assertThat(api.jdbc().sql("SELECT count(*) FROM platform_outbox WHERE event_type = 'ingestion.upload.recovery-required'")
                    .query(Long.class).single()).isEqualTo(1);
            assertThat(api.sendBytes(admin, "PUT", "/api/v2/workspaces/" + workspace + "/ingestion-requests/" + written
                    + "/content", VALID, Map.of()).body()).contains("UPLOAD_RECOVERY_REQUIRED");
        }
    }

    @Test
    void reconciliationRemovesOnlyTheAttemptsOwnExactCopyAndKeepsAnythingElseForReview() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String request = create(api, admin, workspace, "people.csv");
            String base = "/api/v2/workspaces/" + workspace + "/ingestion-requests/" + request;
            api.sendBytes(admin, "PUT", base + "/content", VALID, Map.of());
            String jobId = V2Api.field(api.post(admin, base + "/submit", null).body(), "jobId");
            WorkspaceId ws = WorkspaceId.parse(workspace);
            JobView job = api.app.getBean(JobQueries.class)
                    .find(WorkspaceContext.system(ws, CorrelationId.random()), JobId.parse(jobId));
            UUID attemptKey = AttemptKeys.of(job.jobId(), 1);
            UUID asset = UUID.fromString(V2Api.field(api.get(admin, base).body(), "assetId"));
            IngestionJobHandler handler = api.app.getBean(IngestionJobHandler.class);

            // The attempt's own finalized, unregistered copy holds exactly the staged bytes: removed, clean.
            Path copy = write(api, new AssetVersionObject(ws.value(), asset, attemptKey).objectKey(), VALID);
            assertThat(handler.reconcile(job, 1, attemptKey)).isEqualTo(Reconciliation.clean());
            assertThat(copy).doesNotExist();

            // Something else under the attempt's quarantine key: kept, uncertain.
            Path other = write(api, new JobArtifactObject(ws.value(), job.jobId().value(), attemptKey, "quarantine")
                    .objectKey(), "other".getBytes(StandardCharsets.UTF_8));
            assertThat(handler.reconcile(job, 1, attemptKey)).isInstanceOf(Reconciliation.Uncertain.class);
            assertThat(other).exists();
            Files.delete(other);

            // Staged bytes that changed: uncertain, nothing removed.
            String stagedKey = api.jdbc().sql("SELECT staged_object_key FROM ingestion_requests").query(String.class).single();
            Files.write(api.root.resolve(stagedKey), "changed".getBytes(StandardCharsets.UTF_8));
            assertThat(handler.reconcile(job, 1, attemptKey)).isInstanceOf(Reconciliation.Uncertain.class);
            assertThat(api.root.resolve(stagedKey)).exists();
        }
    }

    @Test
    void theV1UploadStateConstraintsHoldForIngestionRequests() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.jobs.enabled=false")) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String request = create(api, admin, workspace, "people.csv");
            String[] violations = {
                "UPDATE ingestion_requests SET upload_state = 'UPLOADING'", // a claim needs attempt and owner
                "UPDATE ingestion_requests SET upload_attempt_id = gen_random_uuid()", // INITIALIZED has no claim
                "UPDATE ingestion_requests SET upload_state = 'RECOVERY_REQUIRED'", // recovery names its attempt
                "UPDATE ingestion_requests SET upload_state = 'STAGED', upload_attempt_id = gen_random_uuid()", // metadata
                "UPDATE ingestion_requests SET disposition = 'REGISTERED'", // an outcome needs STAGED bytes
                "UPDATE ingestion_requests SET upload_state = 'DONE'",
                "UPDATE ingestion_requests SET disposition = 'STORED'",
                "UPDATE ingestion_requests SET sha256 = 'ABC'",
                "UPDATE ingestion_requests SET size_bytes = -1",
                "UPDATE ingestion_requests SET declared_size_bytes = -1",
                "UPDATE ingestion_requests SET original_filename = repeat('a', 1025)",
                "UPDATE ingestion_requests SET staged_provider = 'local'", // reference pair
                "UPDATE ingestion_requests SET quarantine_expires_at = now()", // expiry only when quarantined
                "UPDATE ingestion_requests SET target_asset_name = NULL", // one target
                "UPDATE ingestion_requests SET declared_format_id = 'xml'",
            };
            for (String violation : violations) {
                assertThatThrownBy(() -> api.jdbc().sql(violation + " WHERE request_id = :id::uuid").param("id", request)
                        .update()).as(violation).isInstanceOf(DataIntegrityViolationException.class);
            }
            String staged = "UPDATE ingestion_requests SET upload_state = 'STAGED', upload_attempt_id = gen_random_uuid(),"
                    + " staged_provider = 'local', staged_object_key = 'k', size_bytes = 1, sha256 = repeat('a', 64)";
            api.jdbc().sql(staged + " WHERE request_id = :id::uuid").param("id", request).update();
            String[] outcomeViolations = {
                "UPDATE ingestion_requests SET disposition = 'REGISTERED'", // needs job and version
                "UPDATE ingestion_requests SET disposition = 'QUARANTINED'", // needs job, object, expiry
                "UPDATE ingestion_requests SET upload_state = 'INITIALIZED', upload_attempt_id = NULL", // keeps object
            };
            for (String violation : outcomeViolations) {
                assertThatThrownBy(() -> api.jdbc().sql(violation + " WHERE request_id = :id::uuid").param("id", request)
                        .update()).as(violation).isInstanceOf(DataIntegrityViolationException.class);
            }
        }
    }

    private static String create(V2Api api, Client admin, String workspace, String filename) throws Exception {
        return V2Api.field(api.post(admin, "/api/v2/workspaces/" + workspace + "/ingestion-requests",
                V2Api.json(Map.of("connectorId", "file-upload", "originalFilename", filename))).body(), "requestId");
    }

    private static void abandon(V2Api api, String request, UUID attempt, UUID run) {
        api.jdbc().sql("UPDATE ingestion_requests SET upload_state = 'UPLOADING', upload_attempt_id = :attempt,"
                        + " upload_owner_run_id = :run WHERE request_id = :id::uuid")
                .param("attempt", attempt).param("run", run).param("id", request).update();
    }

    private static String state(V2Api api, String request) {
        return api.jdbc().sql("SELECT upload_state FROM ingestion_requests WHERE request_id = :id::uuid")
                .param("id", request).query(String.class).single();
    }

    private static Path write(V2Api api, String key, byte[] bytes) throws Exception {
        Path path = api.root.resolve(key);
        Files.createDirectories(path.getParent());
        Files.write(path, bytes);
        return path;
    }

    private static UploadRecovery recovery(V2Api api) {
        return new UploadRecovery(api.app.getBean(IngestionRepository.class), api.app.getBean(StorageService.class),
                api.app.getBean(DomainEventPublisher.class),
                new TransactionTemplate(api.app.getBean(PlatformTransactionManager.class)), Clock.systemUTC(),
                api.app.getBean(ApplicationRunId.class), api.app.getBean(IngestionSettings.class));
    }
}
