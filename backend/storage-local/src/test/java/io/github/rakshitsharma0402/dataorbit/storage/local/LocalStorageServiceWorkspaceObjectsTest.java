package io.github.rakshitsharma0402.dataorbit.storage.local;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.rakshitsharma0402.dataorbit.storage.api.AssetVersionObject;
import io.github.rakshitsharma0402.dataorbit.storage.api.CleanupResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.IngestionUploadObject;
import io.github.rakshitsharma0402.dataorbit.storage.api.JobArtifactObject;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectCondition;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectEvidence;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectInspectionRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectWriteRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectWriteResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageException;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageFailure;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageTier;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedRemovalRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedTransferRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedTransferResult;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The ADR-0018 operations {@code write}, {@code remove} and {@code inspectObject} on a temporary root. */
class LocalStorageServiceWorkspaceObjectsTest {

    private static final UUID WORKSPACE = UUID.fromString("1d6f4a2b-3c5e-4f70-8a91-b2c3d4e5f607");
    private static final UUID ASSET = UUID.fromString("2e7a5b3c-4d6f-4a81-9b02-c3d4e5f60718");
    private static final UUID VERSION = UUID.fromString("3f8b6c4d-5e7a-4b92-8c13-d4e5f6071829");
    private static final UUID JOB = UUID.fromString("4a9c7d5e-6f8b-4ca3-9d24-e5f60718293a");
    private static final UUID ATTEMPT = UUID.fromString("5bad8e6f-7a9c-4db4-8e35-f60718293a4b");
    private static final byte[] CONTENT = "id,name\n1,Ada\n".getBytes(StandardCharsets.UTF_8);

    @TempDir
    Path temp;

    private Path root;
    private LocalStorageService storage;

    @BeforeEach
    void setUp() throws IOException {
        root = Files.createDirectory(temp.resolve("root")).toRealPath();
        storage = new LocalStorageService(root);
    }

    @Test
    void writesAVersionUnderItsWorkspacePrefixWithCountedBytesAndChecksum() throws Exception {
        ObjectWriteResult written = writeVersion(VERSION, CONTENT);

        String expectedKey = "workspaces/" + WORKSPACE + "/assets/" + ASSET + "/versions/" + VERSION + "/content";
        assertThat(written.reference()).isEqualTo(new StorageReference("local", expectedKey));
        assertThat(written.sizeBytes()).isEqualTo(CONTENT.length);
        assertThat(written.sha256()).isEqualTo(sha256(CONTENT));
        assertThat(root.resolve(expectedKey)).hasBinaryContent(CONTENT);
        assertThat(root.resolve(expectedKey + ".part")).doesNotExist();

        try (StorageReadResult read = storage.open(new StorageReadRequest(written.reference()))) {
            assertThat(read.stream().readAllBytes()).isEqualTo(CONTENT);
            assertThat(read.sizeBytes()).isEqualTo(CONTENT.length);
        }
    }

    @Test
    void writesAJobArtifactUnderItsAttempt() throws Exception {
        ObjectWriteResult written = storage.write(
                new ObjectWriteRequest(new JobArtifactObject(WORKSPACE, JOB, ATTEMPT, "output-1"), 1_000),
                new ByteArrayInputStream(CONTENT));

        assertThat(written.reference().objectKey())
                .isEqualTo("workspaces/" + WORKSPACE + "/jobs/" + JOB + "/" + ATTEMPT + "/output-1");
        assertThat(root.resolve(written.reference().objectKey())).hasBinaryContent(CONTENT);
    }

    @Test
    void writesAnIngestionUploadUnderItsRequestAndAttemptAndRemovesItWithEvidence() throws Exception {
        ObjectWriteResult written = storage.write(
                new ObjectWriteRequest(new IngestionUploadObject(WORKSPACE, JOB, ATTEMPT), 1_000),
                new ByteArrayInputStream(CONTENT));

        assertThat(written.reference().objectKey())
                .isEqualTo("workspaces/" + WORKSPACE + "/ingestion/" + JOB + "/uploads/" + ATTEMPT + "/content");
        assertThat(root.resolve(written.reference().objectKey())).hasBinaryContent(CONTENT);
        assertThat(storage.remove(new VerifiedRemovalRequest(written.reference(), written.sizeBytes(), written.sha256())))
                .isEqualTo(CleanupResult.REMOVED);
        assertThat(root.resolve(written.reference().objectKey())).doesNotExist();
    }

    @Test
    void twoVersionsNeverShareAnObject() throws Exception {
        UUID second = UUID.fromString("6cbe9f70-8bad-4ec5-9f46-0718293a4b5c");
        ObjectWriteResult first = writeVersion(VERSION, CONTENT);
        ObjectWriteResult other = writeVersion(second, "other".getBytes(StandardCharsets.UTF_8));

        assertThat(first.reference()).isNotEqualTo(other.reference());
        assertThat(root.resolve(first.reference().objectKey())).hasBinaryContent(CONTENT);
    }

    @Test
    void neverOverwritesAnExistingObject() throws Exception {
        writeVersion(VERSION, CONTENT);

        assertFailure(() -> writeVersion(VERSION, "replacement".getBytes(StandardCharsets.UTF_8)),
                StorageFailure.OBJECT_ALREADY_EXISTS);

        assertThat(root.resolve(versionKey(VERSION))).hasBinaryContent(CONTENT);
    }

    @Test
    void anOversizedSourceLeavesNothingBehind() {
        assertFailure(
                () -> storage.write(
                        new ObjectWriteRequest(new AssetVersionObject(WORKSPACE, ASSET, VERSION), CONTENT.length - 1),
                        new ByteArrayInputStream(CONTENT)),
                StorageFailure.SIZE_LIMIT_EXCEEDED);

        assertThat(root.resolve(versionKey(VERSION))).doesNotExist();
        assertThat(root.resolve(versionKey(VERSION) + ".part")).doesNotExist();
    }

    @Test
    void aSourceThatFailsMidStreamRemovesOnlyItsOwnTemporaryObject() {
        InputStream failing = new InputStream() {
            private int served;

            @Override
            public int read() throws IOException {
                if (served++ < 4) {
                    return 'x';
                }
                throw new IOException("client went away");
            }
        };

        assertThatThrownBy(() -> storage.write(
                        new ObjectWriteRequest(new AssetVersionObject(WORKSPACE, ASSET, VERSION), 1_000), failing))
                .isInstanceOf(IOException.class)
                .hasMessage("client went away");
        assertThat(root.resolve(versionKey(VERSION))).doesNotExist();
        assertThat(root.resolve(versionKey(VERSION) + ".part")).doesNotExist();
    }

    @Test
    void refusesToWriteThroughASymbolicLinkInTheWorkspacePrefix() throws Exception {
        Path outside = Files.createDirectory(temp.resolve("outside"));
        Files.createDirectories(root.resolve("workspaces"));
        Files.createSymbolicLink(root.resolve("workspaces/" + WORKSPACE), outside);

        assertFailure(() -> writeVersion(VERSION, CONTENT), StorageFailure.OBJECT_KEY_REJECTED);

        try (var entries = Files.list(outside)) {
            assertThat(entries).isEmpty();
        }
    }

    @Test
    void removesAVersionOnlyWhenSizeAndChecksumMatch() throws Exception {
        ObjectWriteResult written = writeVersion(VERSION, CONTENT);

        assertThat(storage.remove(new VerifiedRemovalRequest(written.reference(), written.sizeBytes(), written.sha256())))
                .isEqualTo(CleanupResult.REMOVED);
        assertThat(root.resolve(versionKey(VERSION))).doesNotExist();

        assertThat(storage.remove(new VerifiedRemovalRequest(written.reference(), written.sizeBytes(), written.sha256())))
                .isEqualTo(CleanupResult.ALREADY_ABSENT);
    }

    @Test
    void aChangedObjectIsKept() throws Exception {
        ObjectWriteResult written = writeVersion(VERSION, CONTENT);
        byte[] changed = "id,name\n1,Bob\n".getBytes(StandardCharsets.UTF_8); // same size, other bytes
        Files.write(root.resolve(versionKey(VERSION)), changed);

        assertFailure(
                () -> storage.remove(new VerifiedRemovalRequest(written.reference(), written.sizeBytes(), written.sha256())),
                StorageFailure.CHECKSUM_MISMATCH);
        assertFailure(
                () -> storage.remove(new VerifiedRemovalRequest(written.reference(), written.sizeBytes() + 1, sha256(changed))),
                StorageFailure.CHECKSUM_MISMATCH);

        assertThat(root.resolve(versionKey(VERSION))).hasBinaryContent(changed);
    }

    @Test
    void refusesToRemoveStagingTemporaryOrLinkedObjects() throws Exception {
        UUID dataset = UUID.fromString("7dcfa081-9cbe-4fd6-8a57-18293a4b5c6d");
        StagingResult staged = storage.stage(
                new StagingRequest(dataset, ATTEMPT, "a.csv", 1_000), new ByteArrayInputStream(CONTENT));
        String sha = sha256(CONTENT);

        assertFailure(
                () -> storage.remove(new VerifiedRemovalRequest(staged.reference(), CONTENT.length, sha)),
                StorageFailure.OBJECT_KEY_REJECTED);
        assertFailure(
                () -> storage.remove(new VerifiedRemovalRequest(
                        ObjectPaths.reference(versionKey(VERSION) + ".part"), CONTENT.length, sha)),
                StorageFailure.OBJECT_KEY_REJECTED);
        assertFailure(
                () -> storage.remove(new VerifiedRemovalRequest(
                        new StorageReference("s3", versionKey(VERSION)), CONTENT.length, sha)),
                StorageFailure.OBJECT_KEY_REJECTED);

        Path target = Files.createFile(temp.resolve("target.csv"));
        Files.write(target, CONTENT);
        Files.createDirectories(root.resolve(versionKey(VERSION)).getParent());
        Files.createSymbolicLink(root.resolve(versionKey(VERSION)), target);
        assertFailure(
                () -> storage.remove(new VerifiedRemovalRequest(ObjectPaths.reference(versionKey(VERSION)), CONTENT.length, sha)),
                StorageFailure.OBJECT_KEY_REJECTED);
        assertThat(staged.reference().objectKey()).startsWith("staging/");
        assertThat(target).hasBinaryContent(CONTENT);
    }

    @Test
    void v1RetainedObjectsStayReadableInspectableAndRemovable() throws Exception {
        UUID dataset = UUID.fromString("8ed0b192-adcf-4ae7-9b68-293a4b5c6d7e");
        StagingResult staged = storage.stage(
                new StagingRequest(dataset, ATTEMPT, "a.csv", 1_000), new ByteArrayInputStream(CONTENT));
        VerifiedTransferResult hot = storage.transfer(
                new VerifiedTransferRequest(dataset, staged.reference(), StorageTier.HOT, staged.sha256Checksum()));

        try (StorageReadResult read = storage.open(new StorageReadRequest(hot.destinationReference()))) {
            assertThat(read.stream().readAllBytes()).isEqualTo(CONTENT);
        }
        ObjectEvidence evidence = storage.inspectObject(new ObjectInspectionRequest(hot.destinationReference()));
        assertThat(evidence.condition()).isEqualTo(ObjectCondition.FINALIZED);
        assertThat(evidence.observedSha256()).isEqualTo(sha256(CONTENT));

        assertThat(storage.remove(new VerifiedRemovalRequest(hot.destinationReference(), CONTENT.length, sha256(CONTENT))))
                .isEqualTo(CleanupResult.REMOVED);
        assertThat(root.resolve(hot.destinationReference().objectKey())).doesNotExist();
    }

    @Test
    void inspectsWorkspaceObjectsWithoutChangingAnything() throws Exception {
        ObjectWriteResult written = writeVersion(VERSION, CONTENT);

        ObjectEvidence finalized = storage.inspectObject(new ObjectInspectionRequest(written.reference()));
        assertThat(finalized.condition()).isEqualTo(ObjectCondition.FINALIZED);
        assertThat(finalized.observedSizeBytes()).isEqualTo(CONTENT.length);
        assertThat(finalized.observedSha256()).isEqualTo(written.sha256());

        UUID missingVersion = UUID.fromString("9fe1c2a3-bed0-4bf8-8c79-3a4b5c6d7e8f");
        ObjectEvidence missing =
                storage.inspectObject(new ObjectInspectionRequest(ObjectPaths.reference(versionKey(missingVersion))));
        assertThat(missing.condition()).isEqualTo(ObjectCondition.MISSING);
        assertThat(root.resolve("workspaces/" + WORKSPACE + "/assets/" + ASSET + "/versions/" + missingVersion))
                .doesNotExist();

        Path part = Files.writeString(root.resolve(versionKey(VERSION) + ".part"), "partial");
        assertThat(storage.inspectObject(new ObjectInspectionRequest(ObjectPaths.reference(versionKey(VERSION) + ".part")))
                        .condition())
                .isEqualTo(ObjectCondition.TEMPORARY);
        assertThat(part).hasContent("partial");
    }

    @Test
    void reportsALinkedObjectAsUnreadableWithoutFollowingIt() throws Exception {
        Path target = Files.writeString(temp.resolve("secret.txt"), "outside");
        Files.createDirectories(root.resolve(versionKey(VERSION)).getParent());
        Files.createSymbolicLink(root.resolve(versionKey(VERSION)), target);

        ObjectEvidence evidence =
                storage.inspectObject(new ObjectInspectionRequest(ObjectPaths.reference(versionKey(VERSION))));

        assertThat(evidence.condition()).isEqualTo(ObjectCondition.UNREADABLE);
        assertThat(evidence.observedSha256()).isNull();
    }

    @Test
    void refusesInspectionThroughALinkedDirectory() throws Exception {
        Path outside = Files.createDirectory(temp.resolve("outside"));
        Files.createDirectories(root.resolve("workspaces"));
        Files.createSymbolicLink(root.resolve("workspaces/" + WORKSPACE), outside);

        assertFailure(
                () -> storage.inspectObject(new ObjectInspectionRequest(ObjectPaths.reference(versionKey(VERSION)))),
                StorageFailure.OBJECT_KEY_REJECTED);
    }

    @Test
    void artifactNamesAreCodeChosenTokens() {
        for (String bad : new String[] {"", "Upper", "../x", "a/b", "a.csv", "-lead", "x".repeat(65)}) {
            assertThatThrownBy(() -> new JobArtifactObject(WORKSPACE, JOB, ATTEMPT, bad))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    private ObjectWriteResult writeVersion(UUID version, byte[] content) throws IOException {
        return storage.write(
                new ObjectWriteRequest(new AssetVersionObject(WORKSPACE, ASSET, version), 1_000),
                new ByteArrayInputStream(content));
    }

    private static String versionKey(UUID version) {
        return "workspaces/" + WORKSPACE + "/assets/" + ASSET + "/versions/" + version + "/content";
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static void assertFailure(ThrowingCallable call, StorageFailure failure) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(StorageException.class, e -> assertThat(e.failure()).isEqualTo(failure));
    }
}
