package io.github.rakshitsharma0402.dataorbit.storage.local;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.rakshitsharma0402.dataorbit.storage.api.StorageException;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageFailure;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.MalformedInputException;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

class ReadFailureStreamTest {

    @Test
    void passesBytesThroughUnchanged() throws IOException {
        byte[] content = {1, 2, 3, 4, 5};
        try (InputStream in = new ReadFailureStream(new ByteArrayInputStream(content))) {
            assertThat(in.read()).isEqualTo(1);
            assertThat(in.skip(1)).isEqualTo(1);
            assertThat(in.available()).isEqualTo(3);
            assertThat(in.readAllBytes()).containsExactly(3, 4, 5);
            assertThat(in.read()).isEqualTo(-1);
        }
    }

    @Test
    void reportsEveryReadPathFailureAsReadFailedWithTheOriginalCause() {
        IOException disk = new IOException("device error");
        InputStream in = new ReadFailureStream(new BrokenStream(disk));

        assertReadFailed(in::read, disk);
        assertReadFailed(() -> in.read(new byte[8]), disk);
        assertReadFailed(() -> in.read(new byte[8], 0, 8), disk);
        assertReadFailed(() -> in.skip(4), disk);
        assertReadFailed(in::available, disk);
        assertReadFailed(in::readAllBytes, disk);
    }

    @Test
    void wrapsACharacterCodingExceptionSoItCannotBeMistakenForInvalidContent() {
        CharacterCodingException coding = new MalformedInputException(1);
        InputStream in = new ReadFailureStream(new BrokenStream(coding));

        assertReadFailed(in::read, coding);
    }

    @Test
    void leavesAnExistingStorageExceptionAsItIs() {
        StorageException original = new StorageException(StorageFailure.READ_FAILED, "already wrapped");
        InputStream in = new ReadFailureStream(new BrokenStream(original));

        assertThatThrownBy(in::read).isSameAs(original);
    }

    @Test
    void closePassesThrough() {
        IOException closeFailure = new IOException("close failed");
        InputStream in = new ReadFailureStream(new InputStream() {
            @Override
            public int read() {
                return -1;
            }

            @Override
            public void close() throws IOException {
                throw closeFailure;
            }
        });

        assertThatThrownBy(in::close).isSameAs(closeFailure);
    }

    private static void assertReadFailed(ThrowingCallable call, IOException cause) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        StorageException.class, e -> assertThat(e.failure()).isEqualTo(StorageFailure.READ_FAILED))
                .hasMessage("reading the stored object failed")
                .hasCause(cause);
    }

    /** Fails every read-path call with the same exception. */
    private static final class BrokenStream extends InputStream {
        private final IOException failure;

        BrokenStream(IOException failure) {
            this.failure = failure;
        }

        @Override
        public int read() throws IOException {
            throw failure;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            throw failure;
        }

        @Override
        public long skip(long n) throws IOException {
            throw failure;
        }

        @Override
        public int available() throws IOException {
            throw failure;
        }
    }
}
