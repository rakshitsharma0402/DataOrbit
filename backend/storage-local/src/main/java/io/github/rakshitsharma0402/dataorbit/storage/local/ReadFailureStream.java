package io.github.rakshitsharma0402.dataorbit.storage.local;

import io.github.rakshitsharma0402.dataorbit.storage.api.StorageException;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageFailure;
import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

/**
 * Reports any failure while reading a stored object as {@link StorageFailure#READ_FAILED}.
 *
 * <p>Some content-level exceptions, such as {@code CharacterCodingException}, are also {@link
 * IOException}s. Wrapping storage read failures in an unmistakable type lets Validation treat them as
 * operational failures and never as invalid CSV (drill "Storage.open stream throws", handbook chapter
 * 29). The stream adds no buffering; {@link #close()} passes failures through unchanged.
 */
final class ReadFailureStream extends InputStream {

    private final InputStream delegate;

    ReadFailureStream(InputStream delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public int read() throws IOException {
        try {
            return delegate.read();
        } catch (IOException e) {
            throw readFailed(e);
        }
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        try {
            return delegate.read(buffer, offset, length);
        } catch (IOException e) {
            throw readFailed(e);
        }
    }

    @Override
    public long skip(long n) throws IOException {
        try {
            return delegate.skip(n);
        } catch (IOException e) {
            throw readFailed(e);
        }
    }

    @Override
    public int available() throws IOException {
        try {
            return delegate.available();
        } catch (IOException e) {
            throw readFailed(e);
        }
    }

    @Override
    public void close() throws IOException {
        delegate.close();
    }

    private static StorageException readFailed(IOException cause) {
        if (cause instanceof StorageException storageException) {
            return storageException;
        }
        return new StorageException(StorageFailure.READ_FAILED, "reading the stored object failed", cause);
    }
}
