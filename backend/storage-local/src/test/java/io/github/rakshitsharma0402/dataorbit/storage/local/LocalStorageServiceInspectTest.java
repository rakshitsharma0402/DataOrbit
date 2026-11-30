package io.github.rakshitsharma0402.dataorbit.storage.local;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectCondition;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectEvidence;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageException;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageFailure;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageInspection;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageInspectionRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageTier;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedTransferRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedTransferResult;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code inspect} on a temporary root. Every test checks that the whole storage tree is identical
 * before and after: inspection never changes evidence.
 */
class LocalStorageServiceInspectTest {

    private static final UUID DATASET = UUID.fromString("0b7e3c1e-6a8f-4c2e-9d55-0f2a4a3f9b10");
    private static final UUID OTHER_DATASET = UUID.fromString("9a1b2c3d-4e5f-4a6b-8c7d-0e1f2a3b4c5d");
    private static final UUID ATTEMPT = UUID.fromString("5f1d2c3b-7e8a-4b9c-8d0e-1f2a3b4c5d6e");
    private static final UUID LOST_ATTEMPT = UUID.fromString("11111111-2222-4333-8444-555555555555");

    @TempDir
    Path temp;

    private Path root;
    private LocalStorageService storage;
    private Map<String, String> before;

    @BeforeEach
    void setUp() throws IOException {
        root = Files.createDirectory(temp.resolve("root")).toRealPath();
        storage = new LocalStorageService(root);
    }

    @AfterEach
    void treeIsUnchanged() throws IOException {
        if (before != null) {
            assertThat(snapshot()).isEqualTo(before);
        }
    }

    @Test
    void reportsFinalizedObjectsWithSizeChecksumAndAttempt() throws IOException {
        byte[] content = "id,name\n1,a\n".getBytes();
        StagingResult staged = storage.stage(
                new StagingRequest(DATASET, ATTEMPT, "a.csv", 1_000), new ByteArrayInputStream(content));
        VerifiedTransferResult hot = storage.transfer(
                new VerifiedTransferRequest(DATASET, staged.reference(), StorageTier.HOT, staged.sha256Checksum()));

        List<ObjectEvidence> evidence = inspect(List.of(staged.reference(), hot.destinationReference()));

        assertThat(evidence).containsExactly(
                new ObjectEvidence(hot.destinationReference(), ObjectCondition.FINALIZED,
                        (long) content.length, staged.sha256Checksum(), null),
                new ObjectEvidence(staged.reference(), ObjectCondition.FINALIZED,
                        (long) content.length, staged.sha256Checksum(), ATTEMPT));
    }

    @Test
    void discoversAnUnrecordedTemporaryObjectWithItsAttempt() throws IOException {
        Path dir = Files.createDirectories(root.resolve("staging/" + DATASET));
        Files.writeString(dir.resolve(LOST_ATTEMPT + ".csv.part"), "half");

        List<ObjectEvidence> evidence = inspect(List.of());

        assertThat(evidence).singleElement().satisfies(e -> {
            assertThat(e.reference().objectKey()).isEqualTo("staging/" + DATASET + "/" + LOST_ATTEMPT + ".csv.part");
            assertThat(e.condition()).isEqualTo(ObjectCondition.TEMPORARY);
            assertThat(e.observedSizeBytes()).isEqualTo(4L);
            assertThat(e.observedSha256()).hasSize(64);
            assertThat(e.uploadAttemptId()).isEqualTo(LOST_ATTEMPT);
        });
    }

    @Test
    void reportsAnExpectedObjectThatIsAbsentAsMissing() throws IOException {
        StorageReference expected = ObjectPaths.reference("staging/" + DATASET + "/" + ATTEMPT + ".csv");

        List<ObjectEvidence> evidence = inspect(List.of(expected));

        assertThat(evidence).containsExactly(new ObjectEvidence(expected, ObjectCondition.MISSING, null, null, ATTEMPT));
    }

    @Test
    void reportsAFileThatCannotBeReadAsUnreadable() throws IOException {
        assumeFalse("root".equals(System.getProperty("user.name")), "root can read files without permission");
        Path dir = Files.createDirectories(root.resolve("warm/" + DATASET));
        Path locked = Files.writeString(dir.resolve(DATASET + ".csv"), "bytes");
        Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("---------"));
        try {
            List<ObjectEvidence> evidence = inspect(List.of());

            assertThat(evidence).singleElement().satisfies(e -> {
                assertThat(e.condition()).isEqualTo(ObjectCondition.UNREADABLE);
                assertThat(e.observedSizeBytes()).isEqualTo(5L);
                assertThat(e.observedSha256()).isNull();
            });
        } finally {
            Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("rw-------"));
        }
    }

    @Test
    void neverFollowsASymlinkedFileAndReportsItUnreadable() throws IOException {
        Path secret = Files.writeString(temp.resolve("secret.csv"), "outside the root");
        Path dir = Files.createDirectories(root.resolve("hot/" + DATASET));
        Files.createSymbolicLink(dir.resolve(DATASET + ".csv"), secret);

        List<ObjectEvidence> evidence = inspect(List.of());

        assertThat(evidence).containsExactly(new ObjectEvidence(
                ObjectPaths.reference("hot/" + DATASET + "/" + DATASET + ".csv"), ObjectCondition.UNREADABLE, null, null, null));
    }

    @Test
    void anUnexpectedNameHasNoAttempt() throws IOException {
        Path dir = Files.createDirectories(root.resolve("staging/" + DATASET));
        Files.writeString(dir.resolve("notes.txt"), "x");
        Files.writeString(dir.resolve("5F1D2C3B-7E8A-4B9C-8D0E-1F2A3B4C5D6E.csv"), "y");

        assertThat(inspect(List.of())).extracting(ObjectEvidence::uploadAttemptId).containsOnlyNulls();
    }

    @Test
    void anEmptyDatasetGivesNoEvidenceAndCreatesNothing() throws IOException {
        assertThat(inspect(List.of())).isEmpty();
        assertThat(root).isEmptyDirectory();
    }

    @Test
    void refusesExpectedObjectsThatAreNotThisDatasets() throws IOException {
        before = snapshot();

        for (StorageReference foreign : List.of(
                ObjectPaths.reference("staging/" + OTHER_DATASET + "/" + ATTEMPT + ".csv"),
                ObjectPaths.reference("archive/" + DATASET + "/x.csv"),
                ObjectPaths.reference("hot/" + DATASET + "/nested/x.csv"),
                new StorageReference("s3", "hot/" + DATASET + "/" + DATASET + ".csv"))) {
            assertThatThrownBy(() -> storage.inspect(new StorageInspectionRequest(DATASET, List.of(foreign))))
                    .isInstanceOfSatisfying(
                            StorageException.class,
                            e -> assertThat(e.failure()).isEqualTo(StorageFailure.OBJECT_KEY_REJECTED));
        }
    }

    @Test
    void refusesADatasetDirectoryThatIsASymlink() throws IOException {
        Path outside = Files.createDirectory(temp.resolve("outside"));
        Files.writeString(outside.resolve(DATASET + ".csv"), "x");
        Files.createDirectory(root.resolve("cold"));
        Files.createSymbolicLink(root.resolve("cold/" + DATASET), outside);
        before = snapshot();

        assertThatThrownBy(() -> storage.inspect(new StorageInspectionRequest(DATASET, List.of())))
                .isInstanceOfSatisfying(
                        StorageException.class, e -> assertThat(e.failure()).isEqualTo(StorageFailure.OBJECT_KEY_REJECTED));
    }

    @Test
    void parsesAttemptsOnlyFromCanonicalStagingNames() {
        assertThat(LocalStorageService.attemptOf("staging/d/" + ATTEMPT + ".csv")).isEqualTo(ATTEMPT);
        assertThat(LocalStorageService.attemptOf("staging/d/" + ATTEMPT + ".csv.part")).isEqualTo(ATTEMPT);
        assertThat(LocalStorageService.attemptOf("hot/d/" + ATTEMPT + ".csv")).isNull();
        assertThat(LocalStorageService.attemptOf("staging/d/" + ATTEMPT + ".txt")).isNull();
        assertThat(LocalStorageService.attemptOf("staging/d/1-2-3-4-5.csv")).isNull();
        assertThat(LocalStorageService.attemptOf("staging/d/not-a-uuid.csv")).isNull();
    }

    /** Inspects with a before/after snapshot of the whole tree. */
    private List<ObjectEvidence> inspect(List<StorageReference> expected) throws IOException {
        before = snapshot();
        StorageInspection inspection = storage.inspect(new StorageInspectionRequest(DATASET, expected));
        assertThat(inspection.datasetId()).isEqualTo(DATASET);
        return inspection.objects();
    }

    /** Every path under the root with its type, size and modification time; links are not followed. */
    private Map<String, String> snapshot() throws IOException {
        Map<String, String> tree = new TreeMap<>();
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.toList()) {
                BasicFileAttributes attributes =
                        Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                String type = attributes.isSymbolicLink() ? "link" : attributes.isDirectory() ? "dir" : "file";
                tree.put(root.relativize(path).toString(),
                        type + " " + attributes.size() + " " + attributes.lastModifiedTime().toMillis());
            }
        }
        return tree;
    }
}
