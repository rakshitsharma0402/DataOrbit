package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

import io.github.rakshitsharma0402.dataorbit.classification.DatasetClassifier;
import io.github.rakshitsharma0402.dataorbit.configuration.PolicyRevision;
import io.github.rakshitsharma0402.dataorbit.status.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.status.JobCommands;
import io.github.rakshitsharma0402.dataorbit.status.JobState;
import io.github.rakshitsharma0402.dataorbit.status.UploadCommands;
import io.github.rakshitsharma0402.dataorbit.storage.api.CleanupResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.QuarantineRemovalRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.QuarantineRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.QuarantineResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingCleanupRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageInspection;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageInspectionRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedTransferRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedTransferResult;
import io.github.rakshitsharma0402.dataorbit.validation.FileValidator;
import io.github.rakshitsharma0402.dataorbit.workflow.DefaultWorkflowService;
import io.github.rakshitsharma0402.dataorbit.workflow.ExecutionResult;

/**
 * Drill cards 1 and 5 to 8 of handbook chapter 29, end to end on the real application, PostgreSQL
 * and a temporary storage root. The other drills have end-to-end tests elsewhere; the verification
 * matrix ({@code docs/testing/verification-matrix.md}) maps every card to its tests.
 *
 * <p>Faults are injected without production flags: by changing the storage tree under the
 * application, or by assembling the real workflow from the application's own beans with one
 * faulty collaborator. Each drill checks bytes and SHA-256, dataset and job states, events and
 * tasks; drills 5 and 7 then show that the preserved evidence lets a controlled retry finish.
 */
class DrillCardsEndToEndTest {

    private static final byte[] VALID = "id,name,amount\n1,Ada,12.50\n2,Grace,7.25\n".getBytes(StandardCharsets.UTF_8);

    @Test
    void drill01_anUploadStreamThatEndsEarlyIsNeverStaged() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.initialize("sales.csv", 2L * VALID.length);
            try (Socket socket = new Socket("127.0.0.1", api.port())) {
                OutputStream out = socket.getOutputStream();
                out.write(("PUT /api/v1/uploads/" + id + "/content HTTP/1.1\r\nHost: 127.0.0.1\r\n"
                        + "Content-Type: text/csv\r\nContent-Length: " + 2 * VALID.length + "\r\n\r\n")
                        .getBytes(StandardCharsets.US_ASCII));
                out.write(VALID);
                out.flush();
                awaitUploadStateOtherThan(api, id, "INITIALIZED");
            }
            String state = awaitUploadStateOtherThan(api, id, "UPLOADING");

            assertThat(state).isIn("INITIALIZED", "RECOVERY_REQUIRED").isNotEqualTo("STAGED");
            assertThat(finalizedStagingObjects(api, id)).isEmpty();
            assertThat(events(api, id)).doesNotContain("UPLOAD_STAGED");
            if (state.equals("INITIALIZED")) {
                // Nothing was left, so the claim was released and a fresh attempt starts from byte zero.
                assertThat(api.put(id, VALID).statusCode()).isEqualTo(200);
            }
        }
    }

    @Test
    void drill05_aValidationReadFailureFailsTheJobWithoutQuarantine() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("sales.csv", VALID);
            Path staged = stagedFile(api, id);
            Path aside = staged.resolveSibling("aside");
            // The staged object can no longer be read: its path is now a directory.
            Files.move(staged, aside);
            Files.createDirectory(staged);

            String answer = api.execute(id.toString()).body();

            assertThat(answer).contains("\"state\":\"FAILED\"");
            assertThat(job(api, id)).isEqualTo("FAILED|The staged file could not be read for validation.");
            assertThat(disposition(api, id)).isEqualTo("NONE");
            assertThat(events(api, id)).doesNotContain("JOB_QUARANTINING", "JOB_CLASSIFYING");
            assertThat(Files.exists(api.root.resolve("quarantine/" + id))).isFalse();
            assertThat(tasks(api, id)).isEmpty();

            Files.delete(staged);
            Files.move(aside, staged);
            assertThat(api.post("/api/v1/datasets/" + id + "/retry").body()).contains("\"state\":\"COMPLETED\"");
            assertThat(sha256(api.root.resolve("hot/" + id + "/" + id + ".csv"))).isEqualTo(sha256(VALID));
        }
    }

    @Test
    void drill06_aClassifierDefectFailsTheJobWithNoFallbackTier() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("sales.csv", VALID);
            DatasetClassifier broken = request -> {
                throw new IllegalStateException("injected classifier defect");
            };

            ExecutionResult result = workflow(api, broken, storage(api)).execute(id);

            assertThat(result.state()).isEqualTo(JobState.FAILED);
            assertThat(job(api, id)).isEqualTo("FAILED|The file could not be assigned a storage tier.");
            assertThat(jdbc(api).sql("SELECT storage_tier IS NULL FROM processing_jobs WHERE dataset_id = :id")
                    .param("id", id).query(Boolean.class).single()).isTrue();
            assertThat(disposition(api, id)).isEqualTo("NONE");
            assertThat(retainedObjects(api, id)).isEmpty();
            assertThat(sha256(stagedFile(api, id))).isEqualTo(sha256(VALID));
        }
    }

    @Test
    void drill07_aDestinationCopyFailurePreservesTheSourceAndNeverCommitsStored() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("sales.csv", VALID);
            // The destination cannot be written: something that is not a file already holds its name.
            Path destination = api.root.resolve("hot/" + id + "/" + id + ".csv");
            Files.createDirectories(destination);

            assertThat(api.execute(id.toString()).body()).contains("\"state\":\"FAILED\"");

            assertThat(job(api, id)).isEqualTo("FAILED|The file could not be copied to its storage tier and verified.");
            assertThat(disposition(api, id)).isEqualTo("NONE");
            assertThat(sha256(stagedFile(api, id))).isEqualTo(sha256(VALID));
            assertThat(tasks(api, id)).as("no cleanup without a committed outcome").isEmpty();

            Files.delete(destination);
            assertThat(api.post("/api/v1/datasets/" + id + "/retry").body()).contains("\"state\":\"COMPLETED\"");
            assertThat(sha256(destination)).isEqualTo(sha256(VALID));
        }
    }

    @Test
    void drill08_aCopyWhoseChecksumDoesNotMatchIsNeverFinalizedAndStagingStays() throws Exception {
        try (UploadApi api = UploadApi.start()) {
            UUID id = api.staged("sales.csv", VALID);
            StorageService real = storage(api);
            StorageService mismatching = new Delegating(real) {
                @Override
                public VerifiedTransferResult transfer(VerifiedTransferRequest request) throws IOException {
                    VerifiedTransferResult copy = real.transfer(request);
                    return new VerifiedTransferResult(copy.destinationReference(), copy.tier(), copy.sizeBytes(),
                            "00".repeat(32));
                }
            };

            ExecutionResult result = workflow(api, api.app.getBean(DatasetClassifier.class), mismatching).execute(id);

            assertThat(result.state()).isEqualTo(JobState.FAILED);
            assertThat(disposition(api, id)).isEqualTo("NONE");
            assertThat(sha256(stagedFile(api, id))).as("source not removed").isEqualTo(sha256(VALID));
            assertThat(tasks(api, id)).isEmpty();
            assertThat(events(api, id)).doesNotContain("JOB_COMPLETED");
        }
    }

    // --- helpers -------------------------------------------------------------------------------

    private static DefaultWorkflowService workflow(UploadApi api, DatasetClassifier classifier, StorageService storage) {
        return new DefaultWorkflowService(api.app.getBean(UploadCommands.class), api.app.getBean(JobCommands.class),
                api.app.getBean(FileValidator.class), classifier, storage, api.app.getBean(ApplicationRunId.class),
                api.app.getBean(PolicyRevision.class).policyId());
    }

    private static StorageService storage(UploadApi api) {
        return api.app.getBean(StorageService.class);
    }

    private static JdbcClient jdbc(UploadApi api) {
        return api.app.getBean(JdbcClient.class);
    }

    private static Path stagedFile(UploadApi api, UUID id) {
        return api.root.resolve(api.app.getBean(UploadCommands.class).find(id).orElseThrow().staged().location().objectKey());
    }

    private static String awaitUploadStateOtherThan(UploadApi api, UUID id, String state) throws InterruptedException {
        long deadline = System.nanoTime() + 10_000_000_000L;
        while (true) {
            String current = jdbc(api).sql("SELECT upload_state FROM datasets WHERE dataset_id = :id").param("id", id)
                    .query(String.class).single();
            if (!current.equals(state) || System.nanoTime() > deadline) {
                return current;
            }
            Thread.sleep(50);
        }
    }

    private static List<Path> finalizedStagingObjects(UploadApi api, UUID id) throws IOException {
        Path dir = api.root.resolve("staging/" + id);
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(path -> !path.getFileName().toString().endsWith(".part")).toList();
        }
    }

    private static List<Path> retainedObjects(UploadApi api, UUID id) {
        return Stream.of("hot", "warm", "cold", "quarantine")
                .map(area -> api.root.resolve(area + "/" + id + "/" + id + ".csv"))
                .filter(Files::exists)
                .toList();
    }

    private static String job(UploadApi api, UUID id) {
        return jdbc(api).sql("SELECT state || '|' || coalesce(safe_diagnostic, '') FROM processing_jobs WHERE dataset_id = :id")
                .param("id", id).query(String.class).single();
    }

    private static String disposition(UploadApi api, UUID id) {
        return jdbc(api).sql("SELECT disposition FROM datasets WHERE dataset_id = :id").param("id", id)
                .query(String.class).single();
    }

    private static List<String> events(UploadApi api, UUID id) {
        return jdbc(api).sql("SELECT event_type FROM processing_events WHERE dataset_id = :id ORDER BY event_sequence")
                .param("id", id).query(String.class).list();
    }

    private static List<String> tasks(UploadApi api, UUID id) {
        return jdbc(api).sql("SELECT task_type || '|' || state FROM maintenance_tasks WHERE dataset_id = :id")
                .param("id", id).query(String.class).list();
    }

    private static String sha256(Path file) throws Exception {
        return sha256(Files.readAllBytes(file));
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    /** Passes every call to the real storage; drills override one operation. */
    private static class Delegating implements StorageService {
        private final StorageService real;

        Delegating(StorageService real) {
            this.real = real;
        }

        @Override
        public StagingResult stage(StagingRequest request, java.io.InputStream source) throws IOException {
            return real.stage(request, source);
        }

        @Override
        public StorageReadResult open(StorageReadRequest request) throws IOException {
            return real.open(request);
        }

        @Override
        public VerifiedTransferResult transfer(VerifiedTransferRequest request) throws IOException {
            return real.transfer(request);
        }

        @Override
        public QuarantineResult quarantine(QuarantineRequest request) throws IOException {
            return real.quarantine(request);
        }

        @Override
        public CleanupResult cleanupStaging(StagingCleanupRequest request) throws IOException {
            return real.cleanupStaging(request);
        }

        @Override
        public CleanupResult removeQuarantinedObject(QuarantineRemovalRequest request) throws IOException {
            return real.removeQuarantinedObject(request);
        }

        @Override
        public io.github.rakshitsharma0402.dataorbit.storage.api.ObjectWriteResult write(io.github.rakshitsharma0402.dataorbit.storage.api.ObjectWriteRequest request, java.io.InputStream source) throws IOException {
            return real.write(request, source);
        }

        @Override
        public CleanupResult remove(io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedRemovalRequest request) throws IOException {
            return real.remove(request);
        }

        @Override
        public io.github.rakshitsharma0402.dataorbit.storage.api.ObjectEvidence inspectObject(io.github.rakshitsharma0402.dataorbit.storage.api.ObjectInspectionRequest request) throws IOException {
            return real.inspectObject(request);
        }

        @Override
        public StorageInspection inspect(StorageInspectionRequest request) throws IOException {
            return real.inspect(request);
        }
    }
}
