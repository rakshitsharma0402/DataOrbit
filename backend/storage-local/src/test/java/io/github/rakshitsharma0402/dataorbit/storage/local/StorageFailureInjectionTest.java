package io.github.rakshitsharma0402.dataorbit.storage.local;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.sun.management.UnixOperatingSystemMXBean;
import io.github.rakshitsharma0402.dataorbit.storage.api.CleanupResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectCondition;
import io.github.rakshitsharma0402.dataorbit.storage.api.QuarantineRemovalRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.QuarantineRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.QuarantineResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingCleanupRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageException;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageFailure;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageInspectionRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageTier;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedTransferRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedTransferResult;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.lang.management.OperatingSystemMXBean;
import java.nio.channels.FileChannel;
import java.nio.channels.WritableByteChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Milestone 2 evidence: storage failure injection (handbook chapters 19, 25 and 29).
 *
 * <p>Every scenario runs on a temporary root and checks the whole storage tree, not only the return
 * value: after a failure, every file must have exactly the SHA-256 it had before and nothing may have
 * been added (directories are ignored; they are not objects). Every {@link StorageException} raised is
 * also checked for leaking local paths into its message.
 */
@DisplayName("Storage failure injection")
class StorageFailureInjectionTest {

    static final UUID DATASET = UUID.fromString("0b7e3c1e-6a8f-4c2e-9d55-0f2a4a3f9b10");
    static final UUID OTHER_DATASET = UUID.fromString("9a1b2c3d-4e5f-4a6b-8c7d-0e1f2a3b4c5d");
    static final UUID ATTEMPT = UUID.fromString("5f1d2c3b-7e8a-4b9c-8d0e-1f2a3b4c5d6e");
    static final int CHUNK = LocalFiles.BUFFER_BYTES;
    static final int COPY_SIZE = 3 * CHUNK + 11;

    @TempDir
    Path temp;

    Path root;
    Path outside;
    LocalStorageService storage;

    @BeforeEach
    void setUp() throws IOException {
        root = Files.createDirectory(temp.resolve("root")).toRealPath();
        outside = Files.createDirectory(temp.resolve("outside")).toRealPath();
        Files.writeString(outside.resolve("sentinel.csv"), "bytes that must never be touched");
        storage = new LocalStorageService(root);
    }

    // ---------------------------------------------------------------------------------------------
    // STO-01

    @Nested
    @DisplayName("STO-01 streaming stage + checksum: exact bytes and safe finalized staging")
    class Sto01 {

        @ParameterizedTest(name = "{0} bytes")
        @ValueSource(ints = {0, 1, CHUNK - 1, CHUNK, CHUNK + 1, 3 * CHUNK + 7, 5 * 1024 * 1024 + 3})
        void roundTripsExactBytesAtEverySize(int size) throws Exception {
            byte[] content = bytes(size, size);

            StagingResult staged = stage(content, 10_000_000);

            assertThat(staged.sizeBytes()).isEqualTo(size);
            assertThat(staged.sha256Checksum()).isEqualTo(sha256(content));
            assertThat(readBack(staged.reference())).isEqualTo(content);
            assertThat(tree(root)).containsExactly(Map.entry(stagedKey(), "file " + size + " " + sha256(content)));
        }

        @Test
        void acceptsExactlyTheCapAndRejectsCapPlusOneWithoutReadingFurther() throws Exception {
            int cap = 2 * CHUNK + 5;
            StagingResult atCap = stage(bytes(cap, 1), cap);
            Map<String, String> before = tree(root);

            CountingStream oversized = new CountingStream(new ByteArrayInputStream(bytes(cap * 4, 2)));
            expectFailure(
                    () -> storage.stage(new StagingRequest(DATASET, UUID.randomUUID(), "b.csv", cap), oversized),
                    StorageFailure.SIZE_LIMIT_EXCEEDED);

            assertThat(atCap.sizeBytes()).isEqualTo(cap);
            assertThat(oversized.count).isEqualTo(cap + 1L);
            assertThat(tree(root)).isEqualTo(before);
        }

        @ParameterizedTest(name = "source fails after {0} bytes")
        @ValueSource(ints = {0, 1, CHUNK, CHUNK + 1})
        void aSourceFailureLeavesNoObject(int failAfter) throws IOException {
            IOException broken = new IOException("connection reset");
            InputStream source = new FailingStream(bytes(4 * CHUNK, 3), failAfter, broken);

            assertThatThrownBy(() -> storage.stage(new StagingRequest(DATASET, ATTEMPT, "a.csv", 10_000_000), source))
                    .isSameAs(broken);

            assertThat(tree(root)).isEmpty();
        }
    }

    // ---------------------------------------------------------------------------------------------
    // STO-02

    @Nested
    @DisplayName("STO-02 verified transfer interrupted: source preserved, no false retained success")
    class Sto02 {

        byte[] content;
        StagingResult staged;

        @BeforeEach
        void stageSource() throws IOException {
            content = bytes(COPY_SIZE, 20);
            staged = stage(content, 10_000_000);
        }

        @ParameterizedTest(name = "{0}: write fails after {1} bytes")
        @MethodSource("io.github.rakshitsharma0402.dataorbit.storage.local.StorageFailureInjectionTest#tiersAndOffsets")
        void aWriteFailureMidCopyChangesNothing(StorageTier tier, int failAfter) throws IOException {
            IOException diskFull = new IOException("no space left on device");
            Map<String, String> before = tree(root);

            assertThatThrownBy(() -> faulty(writeFailsAfter(failAfter, diskFull)).transfer(request(tier)))
                    .isSameAs(diskFull);

            assertThat(tree(root)).isEqualTo(before);
        }

        @ParameterizedTest(name = "copy {0} before verification")
        @EnumSource(Corruption.class)
        void aCorruptedCopyIsRejectedAndChangesNothing(Corruption corruption) throws IOException {
            Map<String, String> before = tree(root);

            expectFailure(
                    () -> faulty(corruptBeforeVerify(corruption)).transfer(request(StorageTier.WARM)),
                    StorageFailure.CHECKSUM_MISMATCH);

            assertThat(tree(root)).isEqualTo(before);
        }

        @Test
        void aCrashJustBeforeVerificationLeavesNoCopy() throws IOException {
            IOException crash = new IOException("process interrupted");
            Map<String, String> before = tree(root);

            assertThatThrownBy(() -> faulty(failBeforeVerify(crash)).transfer(request(StorageTier.COLD)))
                    .isSameAs(crash);

            assertThat(tree(root)).isEqualTo(before);
        }

        @Test
        void aStagedSourceCorruptedOnDiskIsRejectedAndKeptAsEvidence() throws IOException {
            VerifiedCopyTest.flipOneByte(root.resolve(stagedKey()), CHUNK);
            Map<String, String> before = tree(root);

            expectFailure(() -> storage.transfer(request(StorageTier.HOT)), StorageFailure.CHECKSUM_MISMATCH);

            assertThat(tree(root)).isEqualTo(before);
        }

        @Test
        void anIdenticalExistingCopyIsAcceptedWithoutRewritingAnything() throws IOException {
            VerifiedTransferResult first = storage.transfer(request(StorageTier.HOT));
            Map<String, String> before = tree(root);

            assertThat(storage.transfer(request(StorageTier.HOT))).isEqualTo(first);

            assertThat(tree(root)).isEqualTo(before);
        }

        @Test
        void aDifferentExistingCopyOrAnEarlierPartialCopyIsKept() throws IOException {
            Path hot = Files.createDirectories(root.resolve("hot/" + DATASET));
            Files.writeString(hot.resolve(DATASET + ".csv"), "another object");
            Path warm = Files.createDirectories(root.resolve("warm/" + DATASET));
            Files.writeString(warm.resolve(DATASET + ".csv.part"), "half a copy");
            Map<String, String> before = tree(root);

            expectFailure(() -> storage.transfer(request(StorageTier.HOT)), StorageFailure.OBJECT_ALREADY_EXISTS);
            expectFailure(() -> storage.transfer(request(StorageTier.WARM)), StorageFailure.OBJECT_ALREADY_EXISTS);

            assertThat(tree(root)).isEqualTo(before);
        }

        VerifiedTransferRequest request(StorageTier tier) {
            return new VerifiedTransferRequest(DATASET, staged.reference(), tier, staged.sha256Checksum());
        }
    }

    // ---------------------------------------------------------------------------------------------
    // STO-03

    @Nested
    @DisplayName("STO-03 quarantine verification failure: no false QUARANTINED disposition")
    class Sto03 {

        byte[] invalidCsv;
        StagingResult staged;

        @BeforeEach
        void stageInvalidUpload() throws IOException {
            invalidCsv = ("id,name\n1,\"never closed\n2,b,c\n").repeat(COPY_SIZE / 20).getBytes();
            staged = stage(invalidCsv, 10_000_000);
        }

        @Test
        void aVerifiedQuarantineCopyIsExact() throws IOException {
            QuarantineResult result = storage.quarantine(request());

            assertThat(result.sha256Checksum()).isEqualTo(sha256(invalidCsv));
            assertThat(readBack(result.reference())).isEqualTo(invalidCsv);
            assertThat(readBack(staged.reference())).isEqualTo(invalidCsv);
        }

        @ParameterizedTest(name = "write fails after {0} bytes")
        @ValueSource(ints = {0, 1, CHUNK})
        void aWriteFailureMidCopyChangesNothing(int failAfter) throws IOException {
            IOException diskFull = new IOException("no space left on device");
            Map<String, String> before = tree(root);

            assertThatThrownBy(() -> faulty(writeFailsAfter(failAfter, diskFull)).quarantine(request()))
                    .isSameAs(diskFull);

            assertThat(tree(root)).isEqualTo(before);
        }

        @ParameterizedTest(name = "copy {0} before verification")
        @EnumSource(Corruption.class)
        void aCorruptedCopyIsNeverReportedAsQuarantined(Corruption corruption) throws IOException {
            Map<String, String> before = tree(root);

            expectFailure(() -> faulty(corruptBeforeVerify(corruption)).quarantine(request()),
                    StorageFailure.CHECKSUM_MISMATCH);

            assertThat(tree(root)).isEqualTo(before);
        }

        @Test
        void aCrashJustBeforeVerificationLeavesNoCopy() throws IOException {
            IOException crash = new IOException("process interrupted");
            Map<String, String> before = tree(root);

            assertThatThrownBy(() -> faulty(failBeforeVerify(crash)).quarantine(request())).isSameAs(crash);

            assertThat(tree(root)).isEqualTo(before);
        }

        @Test
        void aDifferentExistingQuarantineObjectOrPartialCopyIsKept() throws IOException {
            Path dir = Files.createDirectories(root.resolve("quarantine/" + DATASET));
            Files.writeString(dir.resolve(DATASET + ".csv.part"), "half a copy");
            Map<String, String> before = tree(root);

            expectFailure(() -> storage.quarantine(request()), StorageFailure.OBJECT_ALREADY_EXISTS);
            assertThat(tree(root)).isEqualTo(before);

            Files.delete(dir.resolve(DATASET + ".csv.part"));
            Files.writeString(dir.resolve(DATASET + ".csv"), "another object");
            Map<String, String> beforeSecond = tree(root);

            expectFailure(() -> storage.quarantine(request()), StorageFailure.OBJECT_ALREADY_EXISTS);
            assertThat(tree(root)).isEqualTo(beforeSecond);
        }

        QuarantineRequest request() {
            return new QuarantineRequest(DATASET, staged.reference(), staged.sha256Checksum());
        }
    }

    // ---------------------------------------------------------------------------------------------
    // STO-04

    @Nested
    @DisplayName("STO-04 repeat authorized cleanup: idempotent removal, foreign object protected")
    class Sto04 {

        byte[] content;
        StagingResult staged;
        VerifiedTransferResult retained;

        @BeforeEach
        void stageAndRetain() throws IOException {
            content = bytes(COPY_SIZE, 40);
            staged = stage(content, 10_000_000);
            retained = storage.transfer(
                    new VerifiedTransferRequest(DATASET, staged.reference(), StorageTier.HOT, staged.sha256Checksum()));
        }

        @Test
        void repeatingAnAuthorizedCleanupRemovesOnceAndKeepsTheRetainedCopy() throws IOException {
            assertThat(storage.cleanupStaging(cleanup())).isEqualTo(CleanupResult.REMOVED);
            Map<String, String> afterFirst = tree(root);

            assertThat(storage.cleanupStaging(cleanup())).isEqualTo(CleanupResult.ALREADY_ABSENT);
            assertThat(storage.cleanupStaging(cleanup())).isEqualTo(CleanupResult.ALREADY_ABSENT);

            assertThat(tree(root)).isEqualTo(afterFirst).containsOnlyKeys(retained.destinationReference().objectKey());
            assertThat(readBack(retained.destinationReference())).isEqualTo(content);
        }

        @Test
        void aForeignObjectAtTheStagedKeyIsProtected() throws IOException {
            Files.writeString(root.resolve(stagedKey()), "a different upload");
            Map<String, String> before = tree(root);

            expectFailure(() -> storage.cleanupStaging(cleanup()), StorageFailure.CHECKSUM_MISMATCH);

            assertThat(tree(root)).isEqualTo(before);
        }

        @Test
        void aRetainedCopyThatDoesNotMatchBlocksCleanup() throws IOException {
            VerifiedCopyTest.flipOneByte(root.resolve(retained.destinationReference().objectKey()), 3);
            Map<String, String> before = tree(root);

            expectFailure(() -> storage.cleanupStaging(cleanup()), StorageFailure.CHECKSUM_MISMATCH);

            assertThat(tree(root)).isEqualTo(before);
        }

        @Test
        void aMissingRetainedCopyBlocksCleanupWhetherOrNotStagingIsPresent() throws IOException {
            Files.delete(root.resolve(retained.destinationReference().objectKey()));
            Map<String, String> before = tree(root);

            expectFailure(() -> storage.cleanupStaging(cleanup()), StorageFailure.OBJECT_NOT_FOUND);
            assertThat(tree(root)).isEqualTo(before);

            Files.delete(root.resolve(stagedKey()));
            expectFailure(() -> storage.cleanupStaging(cleanup()), StorageFailure.OBJECT_NOT_FOUND);
        }

        @Test
        void quarantineRemovalIsIdempotentAndProtectsAReplacedObject() throws IOException {
            QuarantineResult quarantined = storage.quarantine(
                    new QuarantineRequest(DATASET, staged.reference(), staged.sha256Checksum()));
            QuarantineRemovalRequest removal =
                    new QuarantineRemovalRequest(DATASET, quarantined.reference(), quarantined.sha256Checksum());

            assertThat(storage.removeQuarantinedObject(removal)).isEqualTo(CleanupResult.REMOVED);
            assertThat(storage.removeQuarantinedObject(removal)).isEqualTo(CleanupResult.ALREADY_ABSENT);

            Files.writeString(root.resolve(quarantined.reference().objectKey()), "a later object");
            Map<String, String> before = tree(root);
            expectFailure(() -> storage.removeQuarantinedObject(removal), StorageFailure.CHECKSUM_MISMATCH);
            assertThat(tree(root)).isEqualTo(before);
        }

        StagingCleanupRequest cleanup() {
            return new StagingCleanupRequest(
                    DATASET, staged.reference(), retained.destinationReference(), staged.sha256Checksum());
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Path safety

    @Nested
    @DisplayName("Path safety: no operation reads, writes or deletes outside the storage root (handbook ch. 17)")
    class PathSafety {

        @ParameterizedTest(name = "\"{0}\"")
        @ValueSource(strings = {
            "../outside/sentinel.csv", "staging/../../outside/sentinel.csv", "/etc/passwd", "staging\\..\\x.csv",
            "hot/a\u0000.csv", "", "hot//x.csv", "./hot/x.csv",
        })
        void unsafeKeysCannotEvenBeExpressed(String key) {
            assertThatThrownBy(() -> new StorageReference("local", key)).isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void stageIntoASymlinkedArea() throws IOException {
            Files.createSymbolicLink(root.resolve("staging"), outside);

            expectRejectedAndOutsideUnchanged(() -> stage(bytes(10, 1), 100));
        }

        @Test
        void openThroughASymlinkedAreaOrObject() throws IOException {
            Path fakeDataset = Files.createDirectories(outside.resolve(DATASET.toString()));
            Files.writeString(fakeDataset.resolve(DATASET + ".csv"), "outside bytes");
            Files.createSymbolicLink(root.resolve("hot"), outside);
            Path warm = Files.createDirectories(root.resolve("warm/" + DATASET));
            Files.createSymbolicLink(warm.resolve(DATASET + ".csv"), outside.resolve("sentinel.csv"));

            expectRejectedAndOutsideUnchanged(() -> storage.open(read("hot/" + DATASET + "/" + DATASET + ".csv")));
            expectRejectedAndOutsideUnchanged(() -> storage.open(read("warm/" + DATASET + "/" + DATASET + ".csv")));
        }

        @Test
        void transferToASymlinkedAreaOrFromASymlinkedSource() throws IOException {
            StagingResult staged = stage(bytes(COPY_SIZE, 2), 10_000_000);
            Files.createSymbolicLink(root.resolve("warm"), outside);
            Path link = root.resolve("staging/" + DATASET + "/linked.csv");
            Files.createSymbolicLink(link, outside.resolve("sentinel.csv"));

            expectRejectedAndOutsideUnchanged(() -> storage.transfer(new VerifiedTransferRequest(
                    DATASET, staged.reference(), StorageTier.WARM, staged.sha256Checksum())));
            expectRejectedAndOutsideUnchanged(() -> storage.transfer(new VerifiedTransferRequest(
                    DATASET, ObjectPaths.reference("staging/" + DATASET + "/linked.csv"), StorageTier.HOT,
                    sha256(Files.readAllBytes(outside.resolve("sentinel.csv"))))));
        }

        @Test
        void quarantineToASymlinkedArea() throws IOException {
            StagingResult staged = stage(bytes(COPY_SIZE, 3), 10_000_000);
            Files.createSymbolicLink(root.resolve("quarantine"), outside);

            expectRejectedAndOutsideUnchanged(() -> storage.quarantine(
                    new QuarantineRequest(DATASET, staged.reference(), staged.sha256Checksum())));
        }

        @Test
        void cleanupCannotBeAuthorizedByAMatchingCopyOutsideTheRoot() throws IOException {
            byte[] content = bytes(COPY_SIZE, 4);
            StagingResult staged = stage(content, 10_000_000);
            Path fakeDataset = Files.createDirectories(outside.resolve(DATASET.toString()));
            Files.write(fakeDataset.resolve(DATASET + ".csv"), content);
            Files.createSymbolicLink(root.resolve("hot"), outside);

            expectRejectedAndOutsideUnchanged(() -> storage.cleanupStaging(new StagingCleanupRequest(
                    DATASET, staged.reference(), ObjectPaths.reference("hot/" + DATASET + "/" + DATASET + ".csv"),
                    staged.sha256Checksum())));
            assertThat(readBack(staged.reference())).isEqualTo(content);
        }

        @Test
        void cleanupNeverDeletesThroughASymlinkedStagedObject() throws IOException {
            byte[] content = bytes(COPY_SIZE, 5);
            StagingResult staged = stage(content, 10_000_000);
            VerifiedTransferResult retained = storage.transfer(new VerifiedTransferRequest(
                    DATASET, staged.reference(), StorageTier.HOT, staged.sha256Checksum()));
            Files.write(outside.resolve("copy.csv"), content);
            Files.delete(root.resolve(stagedKey()));
            Files.createSymbolicLink(root.resolve(stagedKey()), outside.resolve("copy.csv"));

            expectRejectedAndOutsideUnchanged(() -> storage.cleanupStaging(new StagingCleanupRequest(
                    DATASET, staged.reference(), retained.destinationReference(), staged.sha256Checksum())));
        }

        @Test
        void quarantineRemovalNeverDeletesThroughASymlink() throws IOException {
            String sentinelSha = sha256(Files.readAllBytes(outside.resolve("sentinel.csv")));
            StorageReference key = ObjectPaths.reference("quarantine/" + DATASET + "/" + DATASET + ".csv");
            Path dir = Files.createDirectories(root.resolve("quarantine/" + DATASET));
            Files.createSymbolicLink(dir.resolve(DATASET + ".csv"), outside.resolve("sentinel.csv"));

            expectRejectedAndOutsideUnchanged(() -> storage.removeQuarantinedObject(
                    new QuarantineRemovalRequest(DATASET, key, sentinelSha)));

            Files.delete(dir.resolve(DATASET + ".csv"));
            Files.delete(dir);
            Files.copy(outside.resolve("sentinel.csv"), outside.resolve(DATASET + ".csv"));
            Files.createSymbolicLink(dir, outside);

            expectRejectedAndOutsideUnchanged(() -> storage.removeQuarantinedObject(
                    new QuarantineRemovalRequest(DATASET, key, sentinelSha)));
        }

        @Test
        void inspectRefusesASymlinkedDatasetDirectoryAndNeverFollowsASymlinkedFile() throws IOException {
            Files.createDirectory(root.resolve("cold"));
            Files.createSymbolicLink(root.resolve("cold/" + DATASET), outside);

            expectRejectedAndOutsideUnchanged(() -> storage.inspect(new StorageInspectionRequest(DATASET, List.of())));

            Files.delete(root.resolve("cold/" + DATASET));
            Path dir = Files.createDirectories(root.resolve("hot/" + DATASET));
            Files.createSymbolicLink(dir.resolve(DATASET + ".csv"), outside.resolve("sentinel.csv"));
            Map<String, String> before = tree(outside);

            assertThat(storage.inspect(new StorageInspectionRequest(DATASET, List.of())).objects())
                    .singleElement()
                    .satisfies(e -> {
                        assertThat(e.condition()).isEqualTo(ObjectCondition.UNREADABLE);
                        assertThat(e.observedSha256()).isNull();
                    });
            assertThat(tree(outside)).isEqualTo(before);
        }

        void expectRejectedAndOutsideUnchanged(ThrowingCallable call) throws IOException {
            Map<String, String> before = tree(outside);
            expectFailure(call, StorageFailure.OBJECT_KEY_REJECTED);
            assertThat(tree(outside)).isEqualTo(before);
        }

        StorageReadRequest read(String key) {
            return new StorageReadRequest(ObjectPaths.reference(key));
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Resource safety

    @Nested
    @DisplayName("Resource safety: failing operations do not leak file handles")
    class ResourceSafety {

        static final int REPEATS = 50;
        static final long ALLOWANCE = 5;
        static final UUID FAILING_ATTEMPT = UUID.fromString("22222222-3333-4444-8555-666666666666");

        @Test
        void failingOperationsCloseEveryFileTheyOpen() throws Exception {
            OperatingSystemMXBean os = ManagementFactory.getOperatingSystemMXBean();
            assumeTrue(os instanceof UnixOperatingSystemMXBean, "open file count is only available on Unix JVMs");
            UnixOperatingSystemMXBean unix = (UnixOperatingSystemMXBean) os;

            byte[] content = bytes(COPY_SIZE, 50);
            StagingResult staged = stage(content, 10_000_000);
            VerifiedTransferRequest toHot =
                    new VerifiedTransferRequest(DATASET, staged.reference(), StorageTier.HOT, staged.sha256Checksum());
            VerifiedTransferResult cold = storage.transfer(
                    new VerifiedTransferRequest(DATASET, staged.reference(), StorageTier.COLD, staged.sha256Checksum()));
            VerifiedCopyTest.flipOneByte(root.resolve(cold.destinationReference().objectKey()), 0);
            QuarantineResult quarantined = storage.quarantine(
                    new QuarantineRequest(DATASET, staged.reference(), staged.sha256Checksum()));
            LocalStorageService writeFails = faulty(writeFailsAfter(CHUNK, new IOException("write failed")));
            LocalStorageService corrupts = faulty(corruptBeforeVerify(Corruption.FLIPPED));
            LocalStorageService crashes = faulty(failBeforeVerify(new IOException("interrupted")));

            List<ThrowingCallable> failing = List.of(
                    () -> storage.stage(
                            new StagingRequest(DATASET, FAILING_ATTEMPT, "a.csv", 10_000_000),
                            new FailingStream(content, CHUNK + 1, new IOException("reset"))),
                    () -> storage.stage(
                            new StagingRequest(DATASET, FAILING_ATTEMPT, "a.csv", CHUNK),
                            new ByteArrayInputStream(content)),
                    () -> storage.open(new StorageReadRequest(ObjectPaths.reference("hot/missing.csv"))),
                    () -> writeFails.transfer(toHot),
                    () -> corrupts.transfer(toHot),
                    () -> crashes.transfer(toHot),
                    () -> storage.cleanupStaging(new StagingCleanupRequest(
                            DATASET, staged.reference(), cold.destinationReference(), staged.sha256Checksum())),
                    () -> storage.removeQuarantinedObject(
                            new QuarantineRemovalRequest(DATASET, quarantined.reference(), "0".repeat(64))),
                    () -> {
                        try (StorageReadResult file = storage.open(new StorageReadRequest(staged.reference()))) {
                            file.stream().read();
                            throw new IllegalStateException("consumer failed");
                        }
                    });

            for (ThrowingCallable call : failing) {
                assertThat(catchThrowable(call)).isNotNull();
            }
            Map<String, String> tree = tree(root);
            long before = unix.getOpenFileDescriptorCount();

            for (int i = 0; i < REPEATS; i++) {
                for (ThrowingCallable call : failing) {
                    assertThat(catchThrowable(call)).isNotNull();
                }
            }

            assertThat(unix.getOpenFileDescriptorCount()).isLessThanOrEqualTo(before + ALLOWANCE);
            assertThat(tree(root)).isEqualTo(tree);
        }
    }

    static Stream<Arguments> tiersAndOffsets() {
        return Stream.of(StorageTier.values())
                .flatMap(tier -> Stream.of(0, 1, CHUNK, COPY_SIZE - 1).map(offset -> Arguments.of(tier, offset)));
    }

    // ---------------------------------------------------------------------------------------------
    // Faults

    /** Ways to damage a temporary copy between writing and verification. */
    enum Corruption {
        FLIPPED,
        TRUNCATED,
        EXTENDED;

        void apply(Path copy) throws IOException {
            switch (this) {
                case FLIPPED -> VerifiedCopyTest.flipOneByte(copy, 7);
                case TRUNCATED -> {
                    try (FileChannel channel = FileChannel.open(copy, StandardOpenOption.WRITE)) {
                        channel.truncate(channel.size() - 1);
                    }
                }
                case EXTENDED -> Files.write(copy, new byte[] {0}, StandardOpenOption.APPEND);
            }
        }
    }

    static CopyFaults writeFailsAfter(int bytes, IOException failure) {
        return new CopyFaults() {
            @Override
            public WritableByteChannel wrapDestination(WritableByteChannel destination) {
                return new VerifiedCopyTest.FailAfter(destination, bytes, failure);
            }
        };
    }

    static CopyFaults corruptBeforeVerify(Corruption corruption) {
        return new CopyFaults() {
            @Override
            public void beforeVerify(Path temporaryCopy) throws IOException {
                corruption.apply(temporaryCopy);
            }
        };
    }

    static CopyFaults failBeforeVerify(IOException failure) {
        return new CopyFaults() {
            @Override
            public void beforeVerify(Path temporaryCopy) throws IOException {
                throw failure;
            }
        };
    }

    // ---------------------------------------------------------------------------------------------
    // Helpers

    LocalStorageService faulty(CopyFaults faults) throws IOException {
        return new LocalStorageService(root, faults);
    }

    StagingResult stage(byte[] content, long cap) throws IOException {
        return storage.stage(new StagingRequest(DATASET, ATTEMPT, "a.csv", cap), new ByteArrayInputStream(content));
    }

    static String stagedKey() {
        return "staging/" + DATASET + "/" + ATTEMPT + ".csv";
    }

    byte[] readBack(StorageReference reference) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (StorageReadResult file = storage.open(new StorageReadRequest(reference))) {
            byte[] chunk = new byte[8192];
            int n;
            while ((n = file.stream().read(chunk)) != -1) {
                out.write(chunk, 0, n);
            }
        }
        return out.toByteArray();
    }

    /**
     * Asserts a {@link StorageException} with {@code failure} whose message names no local path, and
     * returns it.
     */
    StorageException expectFailure(ThrowingCallable call, StorageFailure failure) throws IOException {
        Throwable thrown = catchThrowable(call);
        assertThat(thrown)
                .isInstanceOfSatisfying(StorageException.class, e -> assertThat(e.failure()).isEqualTo(failure));
        assertThat(thrown.getMessage())
                .doesNotContain(temp.toString())
                .doesNotContain(temp.toRealPath().toString())
                .doesNotContain(root.toString());
        return (StorageException) thrown;
    }

    /**
     * Every file and symbolic link beneath {@code dir} (relative path, sorted): a file as {@code "file
     * <size> <sha256>"}, a link as {@code "link <target>"}. Links are not followed; directories are
     * left out because they are not objects.
     */
    static Map<String, String> tree(Path dir) throws IOException {
        Map<String, String> tree = new TreeMap<>();
        try (Stream<Path> paths = Files.walk(dir)) {
            for (Path path : paths.toList()) {
                String key = dir.relativize(path).toString().replace('\\', '/');
                if (Files.isSymbolicLink(path)) {
                    tree.put(key, "link " + Files.readSymbolicLink(path));
                } else if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                    byte[] content = Files.readAllBytes(path);
                    tree.put(key, "file " + content.length + " " + sha256(content));
                }
            }
        }
        return tree;
    }

    static byte[] bytes(int length, long seed) {
        byte[] bytes = new byte[length];
        new Random(seed).nextBytes(bytes);
        return bytes;
    }

    static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Counts the bytes handed out. */
    static final class CountingStream extends FilterInputStream {
        long count;

        CountingStream(InputStream in) {
            super(in);
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b != -1) {
                count++;
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) {
                count += n;
            }
            return n;
        }
    }

    /** Hands out bytes until {@code failAfter}, then throws, like a dropped connection. */
    static final class FailingStream extends InputStream {
        private final ByteArrayInputStream bytes;
        private final IOException failure;
        private long remaining;

        FailingStream(byte[] content, long failAfter, IOException failure) {
            this.bytes = new ByteArrayInputStream(content);
            this.remaining = failAfter;
            this.failure = failure;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) == -1 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (remaining <= 0) {
                throw failure;
            }
            int n = bytes.read(b, off, (int) Math.min(len, remaining));
            remaining -= Math.max(n, 0);
            return n;
        }
    }
}
