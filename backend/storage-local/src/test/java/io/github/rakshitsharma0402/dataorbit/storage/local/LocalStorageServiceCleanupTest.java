package io.github.rakshitsharma0402.dataorbit.storage.local;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.rakshitsharma0402.dataorbit.storage.api.CleanupResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.QuarantineRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.QuarantineResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingCleanupRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageException;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageFailure;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageTier;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedTransferRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedTransferResult;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code cleanupStaging} on a temporary root (handbook STO-04). */
class LocalStorageServiceCleanupTest {

    private static final UUID DATASET = UUID.fromString("0b7e3c1e-6a8f-4c2e-9d55-0f2a4a3f9b10");
    private static final UUID OTHER_DATASET = UUID.fromString("9a1b2c3d-4e5f-4a6b-8c7d-0e1f2a3b4c5d");
    private static final UUID ATTEMPT = UUID.fromString("5f1d2c3b-7e8a-4b9c-8d0e-1f2a3b4c5d6e");

    @TempDir
    Path temp;

    private Path root;
    private LocalStorageService storage;
    private byte[] content;
    private StagingResult staged;
    private VerifiedTransferResult retained;

    @BeforeEach
    void setUp() throws IOException {
        root = Files.createDirectory(temp.resolve("root")).toRealPath();
        storage = new LocalStorageService(root);
        content = new byte[200_000];
        new Random(19).nextBytes(content);
        staged = storage.stage(new StagingRequest(DATASET, ATTEMPT, "a.csv", 1_000_000), new ByteArrayInputStream(content));
        retained = storage.transfer(
                new VerifiedTransferRequest(DATASET, staged.reference(), StorageTier.HOT, staged.sha256Checksum()));
    }

    @Test
    void sto04_repeatingAnAuthorizedCleanupIsIdempotentAndKeepsTheRetainedCopy() throws IOException {
        assertThat(storage.cleanupStaging(request(staged.reference(), retained.destinationReference())))
                .isEqualTo(CleanupResult.REMOVED);
        assertThat(stagedFile()).doesNotExist();

        assertThat(storage.cleanupStaging(request(staged.reference(), retained.destinationReference())))
                .isEqualTo(CleanupResult.ALREADY_ABSENT);
        assertThat(Files.readAllBytes(root.resolve(retained.destinationReference().objectKey()))).isEqualTo(content);
    }

    @Test
    void sto04_aForeignObjectAtTheStagedKeyIsProtected() throws IOException {
        Files.writeString(stagedFile(), "different bytes put here later");

        assertFailure(
                () -> storage.cleanupStaging(request(staged.reference(), retained.destinationReference())),
                StorageFailure.CHECKSUM_MISMATCH);

        assertThat(stagedFile()).hasContent("different bytes put here later");
    }

    @Test
    void sto04_aMissingRetainedCopyBlocksCleanupEvenWhenStagingIsAlreadyGone() throws IOException {
        Files.delete(root.resolve(retained.destinationReference().objectKey()));

        assertFailure(
                () -> storage.cleanupStaging(request(staged.reference(), retained.destinationReference())),
                StorageFailure.OBJECT_NOT_FOUND);
        assertThat(Files.readAllBytes(stagedFile())).isEqualTo(content);

        Files.delete(stagedFile());
        assertFailure(
                () -> storage.cleanupStaging(request(staged.reference(), retained.destinationReference())),
                StorageFailure.OBJECT_NOT_FOUND);
    }

    @Test
    void sto04_aRetainedCopyThatDoesNotMatchBlocksCleanup() throws IOException {
        VerifiedCopyTest.flipOneByte(root.resolve(retained.destinationReference().objectKey()), 5);

        assertFailure(
                () -> storage.cleanupStaging(request(staged.reference(), retained.destinationReference())),
                StorageFailure.CHECKSUM_MISMATCH);

        assertThat(Files.readAllBytes(stagedFile())).isEqualTo(content);
    }

    @Test
    void cleansUpAfterQuarantineToo() throws IOException {
        QuarantineResult quarantined = storage.quarantine(
                new QuarantineRequest(DATASET, staged.reference(), staged.sha256Checksum()));

        assertThat(storage.cleanupStaging(request(staged.reference(), quarantined.reference())))
                .isEqualTo(CleanupResult.REMOVED);
    }

    @Test
    void refusesReferencesThatAreNotThisDatasets() throws IOException {
        StorageReference otherStaged = ObjectPaths.reference("staging/" + OTHER_DATASET + "/" + ATTEMPT + ".csv");
        StorageReference otherRetained = ObjectPaths.reference("hot/" + OTHER_DATASET + "/" + OTHER_DATASET + ".csv");
        StorageReference partStaged = ObjectPaths.reference(staged.reference().objectKey() + ".part");
        StorageReference stagingAsRetained = ObjectPaths.reference("staging/" + DATASET + "/other.csv");

        assertFailure(() -> storage.cleanupStaging(request(otherStaged, retained.destinationReference())), StorageFailure.OBJECT_KEY_REJECTED);
        assertFailure(() -> storage.cleanupStaging(request(partStaged, retained.destinationReference())), StorageFailure.OBJECT_KEY_REJECTED);
        assertFailure(() -> storage.cleanupStaging(request(staged.reference(), otherRetained)), StorageFailure.OBJECT_KEY_REJECTED);
        assertFailure(() -> storage.cleanupStaging(request(staged.reference(), stagingAsRetained)), StorageFailure.OBJECT_KEY_REJECTED);
        assertFailure(
                () -> storage.cleanupStaging(new StagingCleanupRequest(
                        OTHER_DATASET, staged.reference(), retained.destinationReference(), staged.sha256Checksum())),
                StorageFailure.OBJECT_KEY_REJECTED);
        assertThat(Files.readAllBytes(stagedFile())).isEqualTo(content);
    }

    @Test
    void aSymlinkAtTheStagedKeyIsRejectedAndItsTargetKept() throws IOException {
        Path elsewhere = Files.write(temp.resolve("elsewhere.csv"), content);
        Files.delete(stagedFile());
        Files.createSymbolicLink(stagedFile(), elsewhere);

        assertFailure(
                () -> storage.cleanupStaging(request(staged.reference(), retained.destinationReference())),
                StorageFailure.OBJECT_KEY_REJECTED);

        assertThat(Files.readAllBytes(elsewhere)).isEqualTo(content);
        assertThat(Files.isSymbolicLink(stagedFile())).isTrue();
    }

    private StagingCleanupRequest request(StorageReference stagedReference, StorageReference retainedReference) {
        return new StagingCleanupRequest(DATASET, stagedReference, retainedReference, staged.sha256Checksum());
    }

    private Path stagedFile() {
        return root.resolve(staged.reference().objectKey());
    }

    private static void assertFailure(ThrowingCallable call, StorageFailure failure) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(StorageException.class, e -> assertThat(e.failure()).isEqualTo(failure));
    }
}
