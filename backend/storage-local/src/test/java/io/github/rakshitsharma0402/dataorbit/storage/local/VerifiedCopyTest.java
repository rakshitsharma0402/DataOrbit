package io.github.rakshitsharma0402.dataorbit.storage.local;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.rakshitsharma0402.dataorbit.storage.api.StorageException;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageFailure;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import io.github.rakshitsharma0402.dataorbit.storage.local.VerifiedCopy.Verified;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.WritableByteChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Random;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The verified-copy protocol on a temporary root, with faults injected through {@link CopyFaults}. */
class VerifiedCopyTest {

    private static final StorageReference DESTINATION = ObjectPaths.reference("hot/d1/d1.csv");

    @TempDir
    Path temp;

    private ObjectPaths paths;
    private Path source;
    private byte[] content;
    private String contentSha;

    @BeforeEach
    void setUp() throws Exception {
        paths = new ObjectPaths(Files.createDirectory(temp.resolve("root")));
        content = new byte[LocalFiles.BUFFER_BYTES * 3 + 99];
        new Random(3).nextBytes(content);
        contentSha = sha256(content);
        source = Files.write(Files.createDirectories(paths.root().resolve("staging/d1")).resolve("a1.csv"), content);
    }

    @Test
    void copiesVerifiesAndFinalizesLeavingTheSourceIntact() throws IOException {
        Verified result = copy(CopyFaults.NONE);

        assertThat(result.destination()).isEqualTo(DESTINATION);
        assertThat(result.sizeBytes()).isEqualTo(content.length);
        assertThat(result.sha256()).isEqualTo(contentSha);
        assertThat(Files.readAllBytes(destination())).isEqualTo(content);
        assertThat(Files.readAllBytes(source)).isEqualTo(content);
        assertThat(part()).doesNotExist();
    }

    @Test
    void aWriteFailurePartWayThroughLeavesNoDestinationAndTheSourceIntact() throws IOException {
        IOException diskFull = new IOException("no space left on device");
        CopyFaults faults = new CopyFaults() {
            @Override
            public WritableByteChannel wrapDestination(WritableByteChannel destination) {
                return new FailAfter(destination, LocalFiles.BUFFER_BYTES + 10, diskFull);
            }
        };

        assertThatThrownBy(() -> copy(faults)).isSameAs(diskFull);

        assertNothingFinalized();
    }

    @Test
    void destinationBytesCorruptedBeforeVerificationAreRejected() throws IOException {
        CopyFaults faults = new CopyFaults() {
            @Override
            public void beforeVerify(Path temporaryCopy) throws IOException {
                flipOneByte(temporaryCopy, 1234);
            }
        };

        assertFailure(() -> copy(faults), StorageFailure.CHECKSUM_MISMATCH);

        assertNothingFinalized();
    }

    @Test
    void aTruncatedDestinationIsRejected() throws IOException {
        CopyFaults faults = new CopyFaults() {
            @Override
            public void beforeVerify(Path temporaryCopy) throws IOException {
                try (FileChannel channel = FileChannel.open(temporaryCopy, StandardOpenOption.WRITE)) {
                    channel.truncate(100);
                }
            }
        };

        assertFailure(() -> copy(faults), StorageFailure.CHECKSUM_MISMATCH);

        assertNothingFinalized();
    }

    @Test
    void aSourceThatNoLongerMatchesItsRecordedChecksumIsRejectedAndLeftAsEvidence() throws IOException {
        flipOneByte(source, 10);
        byte[] corruptedSource = Files.readAllBytes(source);

        assertFailure(() -> copy(CopyFaults.NONE), StorageFailure.CHECKSUM_MISMATCH);

        assertThat(destination()).doesNotExist();
        assertThat(part()).doesNotExist();
        assertThat(Files.readAllBytes(source)).isEqualTo(corruptedSource);
    }

    @Test
    void anIdenticalFinalizedDestinationIsAcceptedWithoutRewritingIt() throws IOException {
        Files.createDirectories(destination().getParent());
        Files.write(destination(), content);
        FileTime before = FileTime.from(Instant.parse("2026-01-01T00:00:00Z"));
        Files.setLastModifiedTime(destination(), before);

        Verified result = copy(CopyFaults.NONE);

        assertThat(result.sha256()).isEqualTo(contentSha);
        assertThat(result.sizeBytes()).isEqualTo(content.length);
        assertThat(Files.getLastModifiedTime(destination())).isEqualTo(before);
        assertThat(part()).doesNotExist();
    }

    @Test
    void aDifferentFinalizedDestinationIsRefusedAndLeftUntouched() throws IOException {
        Files.createDirectories(destination().getParent());
        Files.writeString(destination(), "someone else's bytes");

        assertFailure(() -> copy(CopyFaults.NONE), StorageFailure.OBJECT_ALREADY_EXISTS);

        assertThat(destination()).hasContent("someone else's bytes");
        assertThat(part()).doesNotExist();
        assertThat(Files.readAllBytes(source)).isEqualTo(content);
    }

    @Test
    void anInterruptedEarlierCopyIsRefusedAndLeftForReconciliation() throws IOException {
        Files.createDirectories(destination().getParent());
        Files.writeString(part(), "half a copy");

        assertFailure(() -> copy(CopyFaults.NONE), StorageFailure.OBJECT_ALREADY_EXISTS);

        assertThat(part()).hasContent("half a copy");
        assertThat(destination()).doesNotExist();
    }

    @Test
    void aMissingSourceIsNotFoundAndLeavesNoTemporaryCopy() throws IOException {
        Files.delete(source);

        assertFailure(() -> copy(CopyFaults.NONE), StorageFailure.OBJECT_NOT_FOUND);

        assertThat(part()).doesNotExist();
        assertThat(destination()).doesNotExist();
    }

    @Test
    void aDestinationAreaThatIsASymlinkIsRejected() throws IOException {
        Path outside = Files.createDirectory(temp.resolve("outside"));
        Files.createSymbolicLink(paths.root().resolve("hot"), outside);

        assertFailure(() -> copy(CopyFaults.NONE), StorageFailure.OBJECT_KEY_REJECTED);

        assertThat(outside).isEmptyDirectory();
    }

    private Verified copy(CopyFaults faults) throws IOException {
        return new VerifiedCopy(paths, faults).copy(source, DESTINATION, contentSha);
    }

    private void assertNothingFinalized() throws IOException {
        assertThat(destination()).doesNotExist();
        assertThat(part()).doesNotExist();
        assertThat(Files.readAllBytes(source)).isEqualTo(content);
    }

    private Path destination() {
        return paths.root().resolve("hot/d1/d1.csv");
    }

    private Path part() {
        return paths.root().resolve("hot/d1/d1.csv.part");
    }

    static void flipOneByte(Path file, long position) throws IOException {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
            ByteBuffer one = ByteBuffer.allocate(1);
            channel.read(one, position);
            one.put(0, (byte) (one.get(0) ^ 0xff)).rewind();
            channel.write(one, position);
        }
    }

    private static void assertFailure(ThrowingCallable call, StorageFailure failure) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(StorageException.class, e -> assertThat(e.failure()).isEqualTo(failure));
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    /** Passes writes through until {@code limit} bytes, then fails like a full disk. */
    static final class FailAfter implements WritableByteChannel {
        private final WritableByteChannel delegate;
        private final IOException failure;
        private long remaining;

        FailAfter(WritableByteChannel delegate, long limit, IOException failure) {
            this.delegate = delegate;
            this.remaining = limit;
            this.failure = failure;
        }

        @Override
        public int write(ByteBuffer source) throws IOException {
            if (remaining <= 0) {
                throw failure;
            }
            if (source.remaining() > remaining) {
                ByteBuffer slice = source.slice().limit((int) remaining);
                int written = delegate.write(slice);
                source.position(source.position() + written);
                remaining -= written;
                return written;
            }
            int written = delegate.write(source);
            remaining -= written;
            return written;
        }

        @Override
        public boolean isOpen() {
            return delegate.isOpen();
        }

        @Override
        public void close() throws IOException {
            delegate.close();
        }
    }
}
