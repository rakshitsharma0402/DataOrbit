package io.github.rakshitsharma0402.dataorbit.storage.local;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.rakshitsharma0402.dataorbit.storage.api.StagingRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageException;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageFailure;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageTier;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedTransferRequest;
import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.stream.Stream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code stage} on a temporary root (handbook STO-01, chapter 17 traversal and symlink tests). */
class LocalStorageServiceStageTest {

    private static final UUID DATASET = UUID.fromString("0b7e3c1e-6a8f-4c2e-9d55-0f2a4a3f9b10");
    private static final UUID ATTEMPT = UUID.fromString("5f1d2c3b-7e8a-4b9c-8d0e-1f2a3b4c5d6e");
    private static final String EMPTY_SHA256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";

    @TempDir
    Path temp;

    private Path root;
    private Path outside;
    private LocalStorageService storage;

    @BeforeEach
    void setUp() throws IOException {
        root = Files.createDirectory(temp.resolve("root")).toRealPath();
        outside = Files.createDirectory(temp.resolve("outside"));
        storage = new LocalStorageService(root);
    }

    @Test
    void sto01_stagesExactBytesWithAnIndependentlyMatchingSha256() throws Exception {
        byte[] content = randomBytes(LocalStorageService.BUFFER_BYTES * 16 + 12_345);
        TrackingStream source = new TrackingStream(new ByteArrayInputStream(content));

        StagingResult result = storage.stage(request("sales.csv", 10_000_000), source);

        Path staged = root.resolve("staging").resolve(DATASET.toString()).resolve(ATTEMPT + ".csv");
        assertThat(Files.readAllBytes(staged)).isEqualTo(content);
        assertThat(result.sha256Checksum()).isEqualTo(sha256(content));
        assertThat(result.sizeBytes()).isEqualTo(content.length);
        assertThat(result.datasetId()).isEqualTo(DATASET);
        assertThat(result.reference().provider()).isEqualTo("local");
        assertThat(result.reference().objectKey()).isEqualTo("staging/" + DATASET + "/" + ATTEMPT + ".csv");
        assertThat(result.safeFilename()).isEqualTo("sales.csv");
        assertThat(datasetDirectory()).containsExactly(staged);
        assertThat(source.closed).as("stage must not close the caller's stream").isFalse();
    }

    @Test
    void sto01_stagesAnEmptyUpload() throws IOException {
        StagingResult result = storage.stage(request("empty.csv", 1), InputStream.nullInputStream());

        assertThat(result.sizeBytes()).isZero();
        assertThat(result.sha256Checksum()).isEqualTo(EMPTY_SHA256);
        assertThat(Files.size(root.resolve(result.reference().objectKey()))).isZero();
    }

    @Test
    void acceptsAnUploadOfExactlyTheCap() throws Exception {
        byte[] content = randomBytes(LocalStorageService.BUFFER_BYTES + 1);

        StagingResult result = storage.stage(request("a.csv", content.length), new ByteArrayInputStream(content));

        assertThat(result.sizeBytes()).isEqualTo(content.length);
        assertThat(result.sha256Checksum()).isEqualTo(sha256(content));
    }

    @Test
    void rejectsCapPlusOneWithoutReadingTheRestOrLeavingAnyObject() throws IOException {
        long cap = LocalStorageService.BUFFER_BYTES + 1;
        TrackingStream source = new TrackingStream(new ByteArrayInputStream(randomBytes(1_000_000)));

        assertFailure(() -> storage.stage(request("a.csv", cap), source), StorageFailure.SIZE_LIMIT_EXCEEDED);

        assertThat(source.bytesRead).isEqualTo(cap + 1);
        assertThat(datasetDirectory()).isEmpty();
    }

    @Test
    void refusesToOverwriteAFinalizedObjectAndLeavesItUntouched() throws IOException {
        Path existing = Files.createDirectories(root.resolve("staging").resolve(DATASET.toString()))
                .resolve(ATTEMPT + ".csv");
        Files.writeString(existing, "earlier bytes");

        assertFailure(
                () -> storage.stage(request("a.csv", 100), new ByteArrayInputStream(new byte[10])),
                StorageFailure.OBJECT_ALREADY_EXISTS);

        assertThat(existing).hasContent("earlier bytes");
        assertThat(datasetDirectory()).containsExactly(existing);
    }

    @Test
    void refusesToReuseAnExistingTemporaryObjectAndLeavesItUntouched() throws IOException {
        Path existing = Files.createDirectories(root.resolve("staging").resolve(DATASET.toString()))
                .resolve(ATTEMPT + ".csv.part");
        Files.writeString(existing, "interrupted bytes");

        assertFailure(
                () -> storage.stage(request("a.csv", 100), new ByteArrayInputStream(new byte[10])),
                StorageFailure.OBJECT_ALREADY_EXISTS);

        assertThat(existing).hasContent("interrupted bytes");
        assertThat(datasetDirectory()).containsExactly(existing);
    }

    @Test
    void aSourceFailureMidStreamPropagatesAndLeavesNoObject() throws IOException {
        IOException broken = new IOException("connection reset");
        InputStream source = new FailingStream(randomBytes(200_000), 70_000, broken);

        assertThatThrownBy(() -> storage.stage(request("a.csv", 1_000_000), source)).isSameAs(broken);

        assertThat(datasetDirectory()).isEmpty();
    }

    @Test
    void theUsersFilenameNeverReachesTheObjectKey() throws IOException {
        StagingResult result =
                storage.stage(request("../../outside/passwd", 100), new ByteArrayInputStream(new byte[] {1}));

        assertThat(result.reference().objectKey()).isEqualTo("staging/" + DATASET + "/" + ATTEMPT + ".csv");
        assertThat(result.safeFilename()).isEqualTo("passwd");
        assertThat(outside).isEmptyDirectory();
    }

    @Test
    void refusesAStagingDirectoryThatIsASymlinkOutOfTheRoot() throws IOException {
        Files.createSymbolicLink(root.resolve("staging"), outside);

        assertFailure(
                () -> storage.stage(request("a.csv", 100), new ByteArrayInputStream(new byte[] {1})),
                StorageFailure.OBJECT_KEY_REJECTED);

        assertThat(outside).isEmptyDirectory();
    }

    @Test
    void refusesADatasetDirectoryThatIsASymlink() throws IOException {
        Files.createDirectory(root.resolve("staging"));
        Files.createSymbolicLink(root.resolve("staging").resolve(DATASET.toString()), outside);

        assertFailure(
                () -> storage.stage(request("a.csv", 100), new ByteArrayInputStream(new byte[] {1})),
                StorageFailure.OBJECT_KEY_REJECTED);

        assertThat(outside).isEmptyDirectory();
    }

    @Test
    void operationsFromLaterIssuesAreNotAvailableYet() {
        assertThatThrownBy(() -> storage.transfer(new VerifiedTransferRequest(
                        DATASET, ObjectPaths.reference("staging/x.csv"), StorageTier.HOT, EMPTY_SHA256)))
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("#18");
    }

    private static StagingRequest request(String filename, long cap) {
        return new StagingRequest(DATASET, ATTEMPT, filename, cap);
    }

    private List<Path> datasetDirectory() throws IOException {
        Path dir = root.resolve("staging").resolve(DATASET.toString());
        if (!Files.exists(dir)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(dir)) {
            return files.toList();
        }
    }

    private static void assertFailure(ThrowingCallable call, StorageFailure failure) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(StorageException.class, e -> assertThat(e.failure()).isEqualTo(failure));
    }

    private static byte[] randomBytes(int length) {
        byte[] bytes = new byte[length];
        new Random(42).nextBytes(bytes);
        return bytes;
    }

    private static String sha256(byte[] content) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
    }

    /** Counts bytes handed out and records whether it was closed. */
    private static final class TrackingStream extends FilterInputStream {
        long bytesRead;
        boolean closed;

        TrackingStream(InputStream in) {
            super(in);
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b != -1) {
                bytesRead++;
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) {
                bytesRead += n;
            }
            return n;
        }

        @Override
        public void close() throws IOException {
            closed = true;
            super.close();
        }
    }

    /** Hands out bytes until {@code failAfter}, then throws, like a dropped connection. */
    private static final class FailingStream extends InputStream {
        private final ByteArrayInputStream bytes;
        private final IOException failure;
        private long remainingBeforeFailure;

        FailingStream(byte[] content, long failAfter, IOException failure) {
            this.bytes = new ByteArrayInputStream(content);
            this.remainingBeforeFailure = failAfter;
            this.failure = failure;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) == -1 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (remainingBeforeFailure <= 0) {
                throw failure;
            }
            int n = bytes.read(b, off, (int) Math.min(len, remainingBeforeFailure));
            remainingBeforeFailure -= Math.max(n, 0);
            return n;
        }
    }
}
