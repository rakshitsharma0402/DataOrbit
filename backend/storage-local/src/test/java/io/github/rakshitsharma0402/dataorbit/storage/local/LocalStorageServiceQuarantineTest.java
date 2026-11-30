package io.github.rakshitsharma0402.dataorbit.storage.local;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.rakshitsharma0402.dataorbit.storage.api.QuarantineRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.QuarantineResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageException;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageFailure;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadResult;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.channels.WritableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code quarantine} on a temporary root (handbook STO-03). */
class LocalStorageServiceQuarantineTest {

    private static final UUID DATASET = UUID.fromString("0b7e3c1e-6a8f-4c2e-9d55-0f2a4a3f9b10");
    private static final UUID OTHER_DATASET = UUID.fromString("9a1b2c3d-4e5f-4a6b-8c7d-0e1f2a3b4c5d");
    private static final UUID ATTEMPT = UUID.fromString("5f1d2c3b-7e8a-4b9c-8d0e-1f2a3b4c5d6e");
    private static final String QUARANTINE_KEY = "quarantine/" + DATASET + "/" + DATASET + ".csv";

    @TempDir
    Path temp;

    private Path root;
    private byte[] content;
    private StagingResult staged;

    @BeforeEach
    void setUp() throws IOException {
        root = Files.createDirectory(temp.resolve("root")).toRealPath();
        // Invalid CSV content is still accepted bytes; quarantine copies it exactly.
        content = "id,name\n1,\"unterminated\n2,b,extra\n\u0000".repeat(5_000).getBytes(StandardCharsets.UTF_8);
        staged = new LocalStorageService(root)
                .stage(new StagingRequest(DATASET, ATTEMPT, "bad.csv", 10_000_000), new ByteArrayInputStream(content));
    }

    @Test
    void copiesTheInvalidUploadIntoQuarantineAndKeepsTheSource() throws IOException {
        LocalStorageService storage = new LocalStorageService(root);

        QuarantineResult result = storage.quarantine(request(DATASET));

        assertThat(result.reference()).isEqualTo(ObjectPaths.reference(QUARANTINE_KEY));
        assertThat(result.sizeBytes()).isEqualTo(content.length);
        assertThat(result.sha256Checksum()).isEqualTo(staged.sha256Checksum());
        try (StorageReadResult copy = storage.open(new StorageReadRequest(result.reference()))) {
            assertThat(copy.stream().readAllBytes()).isEqualTo(content);
        }
        assertSourceIntact();
        assertThat(root.resolve(QUARANTINE_KEY + ".part")).doesNotExist();
    }

    @Test
    void sto03_aCorruptedQuarantineCopyIsNeverReportedAsQuarantined() throws IOException {
        LocalStorageService storage = new LocalStorageService(root, new CopyFaults() {
            @Override
            public void beforeVerify(Path temporaryCopy) throws IOException {
                VerifiedCopyTest.flipOneByte(temporaryCopy, 100);
            }
        });

        assertFailure(() -> storage.quarantine(request(DATASET)), StorageFailure.CHECKSUM_MISMATCH);

        assertSourceIntact();
        assertNoQuarantineObject();
    }

    @Test
    void sto03_aWriteFailureDuringQuarantineLeavesNoCopyAndKeepsTheSource() throws IOException {
        IOException failure = new IOException("write failed");
        LocalStorageService storage = new LocalStorageService(root, new CopyFaults() {
            @Override
            public WritableByteChannel wrapDestination(WritableByteChannel destination) {
                return new VerifiedCopyTest.FailAfter(destination, 1_000, failure);
            }
        });

        assertThatThrownBy(() -> storage.quarantine(request(DATASET))).isSameAs(failure);

        assertSourceIntact();
        assertNoQuarantineObject();
    }

    @Test
    void refusesASourceFromAnotherDataset() throws IOException {
        assertFailure(
                () -> new LocalStorageService(root).quarantine(request(OTHER_DATASET)),
                StorageFailure.OBJECT_KEY_REJECTED);
        assertThat(root.resolve("quarantine")).doesNotExist();
    }

    @Test
    void aRetryAfterAVerifiedQuarantineReturnsTheSameResult() throws IOException {
        LocalStorageService storage = new LocalStorageService(root);

        assertThat(storage.quarantine(request(DATASET))).isEqualTo(storage.quarantine(request(DATASET)));
    }

    private QuarantineRequest request(UUID datasetId) {
        return new QuarantineRequest(datasetId, staged.reference(), staged.sha256Checksum());
    }

    private void assertSourceIntact() throws IOException {
        assertThat(Files.readAllBytes(root.resolve(staged.reference().objectKey()))).isEqualTo(content);
    }

    private void assertNoQuarantineObject() {
        assertThat(root.resolve(QUARANTINE_KEY)).doesNotExist();
        assertThat(root.resolve(QUARANTINE_KEY + ".part")).doesNotExist();
    }

    private static void assertFailure(ThrowingCallable call, StorageFailure failure) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(StorageException.class, e -> assertThat(e.failure()).isEqualTo(failure));
    }
}
