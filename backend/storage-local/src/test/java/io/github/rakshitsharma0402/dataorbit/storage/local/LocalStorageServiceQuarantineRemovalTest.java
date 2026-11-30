package io.github.rakshitsharma0402.dataorbit.storage.local;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.rakshitsharma0402.dataorbit.storage.api.CleanupResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.QuarantineRemovalRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.QuarantineRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.QuarantineResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageException;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageFailure;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code removeQuarantinedObject} on a temporary root. */
class LocalStorageServiceQuarantineRemovalTest {

    private static final UUID DATASET = UUID.fromString("0b7e3c1e-6a8f-4c2e-9d55-0f2a4a3f9b10");
    private static final UUID OTHER_DATASET = UUID.fromString("9a1b2c3d-4e5f-4a6b-8c7d-0e1f2a3b4c5d");
    private static final UUID ATTEMPT = UUID.fromString("5f1d2c3b-7e8a-4b9c-8d0e-1f2a3b4c5d6e");

    @TempDir
    Path temp;

    private Path root;
    private LocalStorageService storage;
    private QuarantineResult quarantined;

    @BeforeEach
    void setUp() throws IOException {
        root = Files.createDirectory(temp.resolve("root")).toRealPath();
        storage = new LocalStorageService(root);
        byte[] content = "a,b\n1,\"open quote\n".getBytes(StandardCharsets.UTF_8);
        StagingResult staged =
                storage.stage(new StagingRequest(DATASET, ATTEMPT, "bad.csv", 1_000), new ByteArrayInputStream(content));
        quarantined = storage.quarantine(new QuarantineRequest(DATASET, staged.reference(), staged.sha256Checksum()));
    }

    @Test
    void removesTheAuthorizedObjectThenReportsItAlreadyAbsent() throws IOException {
        assertThat(storage.removeQuarantinedObject(request(DATASET, quarantined.reference())))
                .isEqualTo(CleanupResult.REMOVED);
        assertThat(quarantineFile()).doesNotExist();

        assertThat(storage.removeQuarantinedObject(request(DATASET, quarantined.reference())))
                .isEqualTo(CleanupResult.ALREADY_ABSENT);
    }

    @Test
    void anObjectThatDoesNotMatchTheAuthorizedChecksumIsKept() throws IOException {
        Files.writeString(quarantineFile(), "replaced bytes");

        assertFailure(
                () -> storage.removeQuarantinedObject(request(DATASET, quarantined.reference())),
                StorageFailure.CHECKSUM_MISMATCH);

        assertThat(quarantineFile()).hasContent("replaced bytes");
    }

    @Test
    void refusesAnythingButThisDatasetsQuarantineObject() {
        StorageReference otherDatasets = ObjectPaths.reference("quarantine/" + OTHER_DATASET + "/" + OTHER_DATASET + ".csv");
        StorageReference hotCopy = ObjectPaths.reference("hot/" + DATASET + "/" + DATASET + ".csv");
        StorageReference stagedObject = ObjectPaths.reference("staging/" + DATASET + "/" + ATTEMPT + ".csv");

        assertFailure(() -> storage.removeQuarantinedObject(request(DATASET, otherDatasets)), StorageFailure.OBJECT_KEY_REJECTED);
        assertFailure(() -> storage.removeQuarantinedObject(request(DATASET, hotCopy)), StorageFailure.OBJECT_KEY_REJECTED);
        assertFailure(() -> storage.removeQuarantinedObject(request(DATASET, stagedObject)), StorageFailure.OBJECT_KEY_REJECTED);
        assertFailure(
                () -> storage.removeQuarantinedObject(request(OTHER_DATASET, quarantined.reference())),
                StorageFailure.OBJECT_KEY_REJECTED);
        assertThat(quarantineFile()).exists();
        assertThat(root.resolve(stagedObject.objectKey())).exists();
    }

    @Test
    void aSymlinkAtTheQuarantineKeyIsRejectedAndItsTargetKept() throws IOException {
        Path elsewhere = Files.writeString(temp.resolve("elsewhere.csv"), "keep me");
        Files.delete(quarantineFile());
        Files.createSymbolicLink(quarantineFile(), elsewhere);

        assertFailure(
                () -> storage.removeQuarantinedObject(request(DATASET, quarantined.reference())),
                StorageFailure.OBJECT_KEY_REJECTED);

        assertThat(elsewhere).hasContent("keep me");
    }

    private QuarantineRemovalRequest request(UUID datasetId, StorageReference reference) {
        return new QuarantineRemovalRequest(datasetId, reference, quarantined.sha256Checksum());
    }

    private Path quarantineFile() {
        return root.resolve(quarantined.reference().objectKey());
    }

    private static void assertFailure(ThrowingCallable call, StorageFailure failure) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(StorageException.class, e -> assertThat(e.failure()).isEqualTo(failure));
    }
}
