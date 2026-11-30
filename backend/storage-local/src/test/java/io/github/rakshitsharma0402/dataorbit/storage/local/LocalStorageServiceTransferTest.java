package io.github.rakshitsharma0402.dataorbit.storage.local;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.rakshitsharma0402.dataorbit.storage.api.StagingRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageException;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageFailure;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageTier;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedTransferRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedTransferResult;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.channels.WritableByteChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** {@code transfer} on a temporary root (handbook STO-02 and the ch. 29 transfer drills). */
class LocalStorageServiceTransferTest {

    private static final UUID DATASET = UUID.fromString("0b7e3c1e-6a8f-4c2e-9d55-0f2a4a3f9b10");
    private static final UUID OTHER_DATASET = UUID.fromString("9a1b2c3d-4e5f-4a6b-8c7d-0e1f2a3b4c5d");
    private static final UUID ATTEMPT = UUID.fromString("5f1d2c3b-7e8a-4b9c-8d0e-1f2a3b4c5d6e");

    @TempDir
    Path temp;

    private Path root;
    private byte[] content;
    private StagingResult staged;

    @BeforeEach
    void setUp() throws IOException {
        root = Files.createDirectory(temp.resolve("root")).toRealPath();
        content = new byte[LocalFiles.BUFFER_BYTES * 5 + 321];
        new Random(11).nextBytes(content);
        staged = new LocalStorageService(root)
                .stage(new StagingRequest(DATASET, ATTEMPT, "sales.csv", 10_000_000), new ByteArrayInputStream(content));
    }

    @ParameterizedTest
    @EnumSource(StorageTier.class)
    void transfersIntoEachTierAndKeepsTheSource(StorageTier tier) throws IOException {
        LocalStorageService storage = new LocalStorageService(root);

        VerifiedTransferResult result = storage.transfer(request(tier));

        String key = tier.name().toLowerCase() + "/" + DATASET + "/" + DATASET + ".csv";
        assertThat(result.destinationReference()).isEqualTo(ObjectPaths.reference(key));
        assertThat(result.tier()).isEqualTo(tier);
        assertThat(result.sizeBytes()).isEqualTo(content.length);
        assertThat(result.sha256Checksum()).isEqualTo(staged.sha256Checksum());
        try (StorageReadResult copy = storage.open(new StorageReadRequest(result.destinationReference()))) {
            assertThat(copy.stream().readAllBytes()).isEqualTo(content);
        }
        assertSourceIntact();
        assertThat(root.resolve(key + ".part")).doesNotExist();
    }

    @Test
    void sto02_aWriteFailureMidCopyPreservesTheSourceAndRetainsNothing() throws IOException {
        IOException failure = new IOException("write failed");
        LocalStorageService storage = new LocalStorageService(root, new CopyFaults() {
            @Override
            public WritableByteChannel wrapDestination(WritableByteChannel destination) {
                return new VerifiedCopyTest.FailAfter(destination, LocalFiles.BUFFER_BYTES * 2, failure);
            }
        });

        assertThatThrownBy(() -> storage.transfer(request(StorageTier.WARM))).isSameAs(failure);

        assertSourceIntact();
        assertNoRetainedObject(StorageTier.WARM);
    }

    @Test
    void sto02_aCorruptedDestinationIsRejectedAndNeverReportedAsRetained() throws IOException {
        LocalStorageService storage = new LocalStorageService(root, new CopyFaults() {
            @Override
            public void beforeVerify(Path temporaryCopy) throws IOException {
                VerifiedCopyTest.flipOneByte(temporaryCopy, 4096);
            }
        });

        assertFailure(() -> storage.transfer(request(StorageTier.HOT)), StorageFailure.CHECKSUM_MISMATCH);

        assertSourceIntact();
        assertNoRetainedObject(StorageTier.HOT);
    }

    @Test
    void aStagedSourceCorruptedOnDiskIsRejectedAndLeftAsEvidence() throws IOException {
        Path source = root.resolve(staged.reference().objectKey());
        VerifiedCopyTest.flipOneByte(source, 0);
        byte[] corrupted = Files.readAllBytes(source);

        assertFailure(() -> new LocalStorageService(root).transfer(request(StorageTier.HOT)), StorageFailure.CHECKSUM_MISMATCH);

        assertThat(Files.readAllBytes(source)).isEqualTo(corrupted);
        assertNoRetainedObject(StorageTier.HOT);
    }

    @Test
    void aRetryAfterAVerifiedCopyReturnsTheSameResult() throws IOException {
        LocalStorageService storage = new LocalStorageService(root);

        VerifiedTransferResult first = storage.transfer(request(StorageTier.COLD));
        VerifiedTransferResult second = storage.transfer(request(StorageTier.COLD));

        assertThat(second).isEqualTo(first);
        assertSourceIntact();
    }

    @Test
    void refusesASourceFromAnotherDataset() throws IOException {
        LocalStorageService storage = new LocalStorageService(root);

        assertFailure(
                () -> storage.transfer(new VerifiedTransferRequest(
                        OTHER_DATASET, staged.reference(), StorageTier.HOT, staged.sha256Checksum())),
                StorageFailure.OBJECT_KEY_REJECTED);
        assertThat(root.resolve("hot")).doesNotExist();
    }

    @Test
    void refusesSourcesThatAreNotFinalizedStagingObjects() throws IOException {
        LocalStorageService storage = new LocalStorageService(root);
        Files.writeString(root.resolve(staged.reference().objectKey() + ".part"), "partial");

        assertFailure(() -> transferFrom(storage, staged.reference().objectKey() + ".part"), StorageFailure.OBJECT_KEY_REJECTED);
        assertFailure(() -> transferFrom(storage, "hot/" + DATASET + "/" + DATASET + ".csv"), StorageFailure.OBJECT_KEY_REJECTED);
        assertFailure(() -> transferFrom(storage, "staging/" + DATASET + "/nested/x.csv"), StorageFailure.OBJECT_KEY_REJECTED);
        assertFailure(
                () -> storage.transfer(new VerifiedTransferRequest(
                        DATASET, new StorageReference("s3", staged.reference().objectKey()), StorageTier.HOT,
                        staged.sha256Checksum())),
                StorageFailure.OBJECT_KEY_REJECTED);
    }

    @Test
    void aMissingOrSymlinkedSourceIsRefused() throws IOException {
        LocalStorageService storage = new LocalStorageService(root);
        Path elsewhere = Files.write(temp.resolve("elsewhere.csv"), content);
        Files.createSymbolicLink(root.resolve("staging/" + DATASET + "/link.csv"), elsewhere);

        assertFailure(() -> transferFrom(storage, "staging/" + DATASET + "/missing.csv"), StorageFailure.OBJECT_NOT_FOUND);
        assertFailure(() -> transferFrom(storage, "staging/" + DATASET + "/link.csv"), StorageFailure.OBJECT_KEY_REJECTED);
    }

    private VerifiedTransferRequest request(StorageTier tier) {
        return new VerifiedTransferRequest(DATASET, staged.reference(), tier, staged.sha256Checksum());
    }

    private VerifiedTransferResult transferFrom(LocalStorageService storage, String sourceKey) throws IOException {
        return storage.transfer(new VerifiedTransferRequest(
                DATASET, ObjectPaths.reference(sourceKey), StorageTier.HOT, staged.sha256Checksum()));
    }

    private void assertSourceIntact() throws IOException {
        assertThat(Files.readAllBytes(root.resolve(staged.reference().objectKey()))).isEqualTo(content);
    }

    private void assertNoRetainedObject(StorageTier tier) {
        String key = tier.name().toLowerCase() + "/" + DATASET + "/" + DATASET + ".csv";
        assertThat(root.resolve(key)).doesNotExist();
        assertThat(root.resolve(key + ".part")).doesNotExist();
    }

    private static void assertFailure(ThrowingCallable call, StorageFailure failure) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(StorageException.class, e -> assertThat(e.failure()).isEqualTo(failure));
    }
}
