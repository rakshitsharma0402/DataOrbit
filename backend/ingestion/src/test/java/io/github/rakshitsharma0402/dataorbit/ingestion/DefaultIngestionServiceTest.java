package io.github.rakshitsharma0402.dataorbit.ingestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.github.rakshitsharma0402.dataorbit.status.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.status.DatasetNotFoundException;
import io.github.rakshitsharma0402.dataorbit.status.DatasetUpload;
import io.github.rakshitsharma0402.dataorbit.status.ObjectLocation;
import io.github.rakshitsharma0402.dataorbit.status.UploadConflictException;
import io.github.rakshitsharma0402.dataorbit.status.UploadState;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectCondition;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectEvidence;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageException;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageFailure;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;

class DefaultIngestionServiceTest {

    private static final long MAX = 1_000;
    private static final ApplicationRunId RUN = ApplicationRunId.random();
    private static final byte[] CSV = "id,name\n1,Ada\n".getBytes(StandardCharsets.UTF_8);

    private final InMemoryUploadCommands commands = new InMemoryUploadCommands();
    private final FakeStorage storage = new FakeStorage();
    private final IngestionService ingestion =
            new DefaultIngestionService(commands, storage, new UploadPolicy(MAX), RUN);

    // ---- initialize -------------------------------------------------------------------------

    @Test
    void initializeReservesANewDatasetWithItsMetadata() {
        UUID id = initialize("sales.csv", 15);

        DatasetUpload row = commands.row(id);
        assertThat(row.state()).isEqualTo(UploadState.INITIALIZED);
        assertThat(row.originalFilename()).isEqualTo("sales.csv");
        assertThat(row.declaredSizeBytes()).isEqualTo(15);
    }

    @Test
    void everyInitializationGetsANewIdentity() {
        Set<UUID> ids = new HashSet<>();
        for (int i = 0; i < 100; i++) {
            ids.add(initialize("a.csv", 1));
        }
        assertThat(ids).hasSize(100);
    }

    @Test
    void theDeclaredSizeMayReachTheMaximumButNotExceedIt() {
        initialize("a.csv", MAX);
        initialize("a.csv", 0);

        assertThatThrownBy(() -> ingestion.initialize(new UploadInitializationRequest("a.csv", MAX + 1)))
                .isInstanceOfSatisfying(UploadTooLargeException.class, e -> {
                    assertThat(e.maxBytes()).isEqualTo(MAX);
                    assertThat(e.datasetId()).isNull();
                });
        assertThat(commands.rows).hasSize(2);
    }

    @Test
    void theFilenameIsBoundedUntrustedMetadata() {
        assertThat(new UploadInitializationRequest("", 1).originalFilename()).isEmpty();
        assertThat(new UploadInitializationRequest("../../etc/passwd", 1).originalFilename()).isEqualTo("../../etc/passwd");
        assertThat(new UploadInitializationRequest("x".repeat(1024), 1).originalFilename()).hasSize(1024);
        assertThatIllegalArgumentException().isThrownBy(() -> new UploadInitializationRequest("x".repeat(1025), 1));
        assertThatIllegalArgumentException().isThrownBy(() -> new UploadInitializationRequest("a\nb.csv", 1));
        assertThatIllegalArgumentException().isThrownBy(() -> new UploadInitializationRequest("a\u0000.csv", 1));
        assertThatIllegalArgumentException().isThrownBy(() -> new UploadInitializationRequest("a\u009b.csv", 1));
        assertThatIllegalArgumentException().isThrownBy(() -> new UploadInitializationRequest("a.csv", -1));
        assertThatNullPointerException().isThrownBy(() -> new UploadInitializationRequest(null, 1));
    }

    // ---- upload: success and refusals -------------------------------------------------------

    @Test
    void uploadStagesTheBytesAndCommitsStagedBeforeReturning() throws Exception {
        UUID id = initialize("sales.csv", CSV.length);

        UploadResult result = ingestion.upload(new UploadRequest(id), new ByteArrayInputStream(CSV));

        assertThat(storage.staged).hasSize(1);
        var request = storage.staged.getFirst();
        assertThat(request.datasetId()).isEqualTo(id);
        assertThat(request.originalFilename()).isEqualTo("sales.csv");
        assertThat(request.maximumAllowedBytes()).isEqualTo(MAX);
        DatasetUpload row = commands.row(id);
        assertThat(row.state()).isEqualTo(UploadState.STAGED);
        assertThat(row.attemptId()).isEqualTo(request.uploadAttemptId());
        assertThat(row.owner()).isEqualTo(RUN);
        StorageReference reference = FakeStorage.stagedKey(request);
        assertThat(row.staged().location()).isEqualTo(new ObjectLocation(reference.provider(), reference.objectKey()));
        assertThat(row.staged().sizeBytes()).isEqualTo(CSV.length);
        assertThat(row.staged().sha256()).isEqualTo(sha256(CSV));
        assertThat(result).isEqualTo(new UploadResult(id, reference, "safe.csv", CSV.length, sha256(CSV)));
        assertThat(storage.inspections).isZero();
    }

    @Test
    void anUnknownDatasetIsNotFoundAndNothingIsStaged() {
        assertThatThrownBy(() -> upload(UUID.randomUUID())).isInstanceOf(DatasetNotFoundException.class);
        assertThat(storage.staged).isEmpty();
    }

    @Test
    void aStagedOrClaimedDatasetIsAConflictAndNothingIsStaged() {
        UUID staged = initialize("a.csv", 1);
        upload(staged);

        assertThatThrownBy(() -> upload(staged)).isInstanceOf(UploadConflictException.class);
        assertThat(storage.staged).hasSize(1);
        assertThat(commands.row(staged).state()).isEqualTo(UploadState.STAGED);
    }

    // ---- upload: failure settlement (decision BE) -------------------------------------------

    @Test
    void tooManyBytesWithNothingLeftReleasesTheClaimAndIsTooLarge() {
        UUID id = initialize("a.csv", 1);
        storage.stager = (request, source) -> {
            throw new StorageException(StorageFailure.SIZE_LIMIT_EXCEEDED, "too large");
        };

        assertThatThrownBy(() -> upload(id)).isInstanceOfSatisfying(UploadTooLargeException.class, e -> {
            assertThat(e.maxBytes()).isEqualTo(MAX);
            assertThat(e.datasetId()).isEqualTo(id);
        });
        assertReleased(id);

        storage.stager = FakeStorage::readAndHash;
        upload(id);
        assertThat(commands.row(id).state()).isEqualTo(UploadState.STAGED);
    }

    @Test
    void anInterruptedStreamWithNothingLeftReleasesTheClaimAndIsIncomplete() {
        UUID id = initialize("a.csv", 1);
        IOException disconnected = new IOException("client went away");
        storage.stager = (request, source) -> {
            throw disconnected;
        };

        assertThatThrownBy(() -> upload(id))
                .isInstanceOf(UploadIncompleteException.class)
                .hasCause(disconnected);
        assertReleased(id);
    }

    @Test
    void anotherAttemptsLeftoversDoNotBlockReleasingThisOne() {
        UUID id = initialize("a.csv", 1);
        storage.stager = (request, source) -> {
            throw new IOException("disk full");
        };
        storage.inspector = last -> List.of(evidence(last.datasetId(), UUID.randomUUID(), ObjectCondition.TEMPORARY));

        assertThatThrownBy(() -> upload(id)).isInstanceOf(UploadIncompleteException.class);
        assertReleased(id);
    }

    @Test
    void upl03_aLeftoverOfThisAttemptKeepsTheEvidenceAndRequiresRecovery() {
        for (ObjectCondition left : List.of(ObjectCondition.TEMPORARY, ObjectCondition.FINALIZED, ObjectCondition.UNREADABLE)) {
            UUID id = initialize("a.csv", 1);
            storage.stager = (request, source) -> {
                throw new IOException("failed after writing");
            };
            storage.inspector = last -> List.of(evidence(last.datasetId(), last.uploadAttemptId(), left));

            assertThatThrownBy(() -> upload(id)).as(left.name()).isInstanceOf(UploadRecoveryRequiredException.class);
            assertThat(commands.row(id).state()).isEqualTo(UploadState.RECOVERY_REQUIRED);
            assertThat(commands.row(id).attemptId()).isEqualTo(storage.staged.getLast().uploadAttemptId());
        }
    }

    @Test
    void upl03_inspectionThatFailsIsNotProofOfNothingLeft() {
        UUID id = initialize("a.csv", 1);
        storage.stager = (request, source) -> {
            throw new IOException("failed");
        };
        storage.inspector = last -> {
            throw new IOException("cannot list staging");
        };

        assertThatThrownBy(() -> upload(id)).isInstanceOf(UploadRecoveryRequiredException.class);
        assertThat(commands.row(id).state()).isEqualTo(UploadState.RECOVERY_REQUIRED);
    }

    @Test
    void upl03_stagedButNotCommittedIsNeverASuccess() {
        UUID id = initialize("a.csv", 1);
        commands.failCommit = new IllegalStateException("database unavailable");

        assertThatThrownBy(() -> upload(id))
                .isInstanceOf(UploadRecoveryRequiredException.class)
                .hasCause(commands.failCommit);
        assertThat(commands.row(id).state()).isEqualTo(UploadState.RECOVERY_REQUIRED);
        assertThat(storage.inspections).isZero();
    }

    @Test
    void upl03_ifTheRecoveryMarkFailsTooTheClaimStaysForReconciliation() {
        UUID id = initialize("a.csv", 1);
        commands.failCommit = new IllegalStateException("database unavailable");
        commands.failMark = new IllegalStateException("still unavailable");

        assertThatThrownBy(() -> upload(id))
                .isInstanceOf(UploadRecoveryRequiredException.class)
                .satisfies(e -> assertThat(e.getCause().getSuppressed()).contains(commands.failMark));
        assertThat(commands.row(id).state()).isEqualTo(UploadState.UPLOADING);
    }

    @Test
    void ifReleasingFailsTheClaimStaysForReconciliation() {
        UUID id = initialize("a.csv", 1);
        storage.stager = (request, source) -> {
            throw new IOException("failed");
        };
        commands.failRelease = new IllegalStateException("database unavailable");

        assertThatThrownBy(() -> upload(id)).isInstanceOf(UploadRecoveryRequiredException.class);
        assertThat(commands.row(id).state()).isEqualTo(UploadState.UPLOADING);
    }

    @Test
    void rejectsNulls() {
        assertThatNullPointerException().isThrownBy(() -> ingestion.initialize(null));
        assertThatNullPointerException().isThrownBy(() -> ingestion.upload(null, InputStream.nullInputStream()));
        assertThatNullPointerException().isThrownBy(() -> ingestion.upload(new UploadRequest(UUID.randomUUID()), null));
        assertThatNullPointerException().isThrownBy(() -> new UploadRequest(null));
        assertThatIllegalArgumentException().isThrownBy(() -> new UploadPolicy(0));
        assertThatNullPointerException()
                .isThrownBy(() -> new DefaultIngestionService(commands, storage, new UploadPolicy(1), null));
    }

    // ---- helpers ----------------------------------------------------------------------------

    private UUID initialize(String filename, long declared) {
        return ingestion.initialize(new UploadInitializationRequest(filename, declared)).datasetId();
    }

    private UploadResult upload(UUID id) {
        return ingestion.upload(new UploadRequest(id), new ByteArrayInputStream(CSV));
    }

    private void assertReleased(UUID id) {
        DatasetUpload row = commands.row(id);
        assertThat(row.state()).isEqualTo(UploadState.INITIALIZED);
        assertThat(row.attemptId()).isNull();
        assertThat(row.owner()).isNull();
    }

    private static ObjectEvidence evidence(UUID datasetId, UUID attemptId, ObjectCondition condition) {
        String key = "staging/" + datasetId + "/" + attemptId + ".csv" + (condition == ObjectCondition.TEMPORARY ? ".part" : "");
        return new ObjectEvidence(new StorageReference("local", key), condition,
                condition == ObjectCondition.UNREADABLE ? null : 3L,
                condition == ObjectCondition.UNREADABLE ? null : "ab".repeat(32), attemptId);
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
