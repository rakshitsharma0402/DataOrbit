package io.github.rakshitsharma0402.dataorbit.storage.api;

import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

/**
 * An open, streaming read of a stored object (handbook chapters 10 and 27).
 *
 * <p>The caller owns this result and must close it, normally with try-with-resources; closing it
 * closes the stream. Consume the stream in bounded chunks: never buffer the whole file.
 *
 * <pre>{@code
 * try (StorageReadResult file = storage.open(request)) {
 *     InputStream source = file.stream();
 *     // read in chunks
 * }
 * }</pre>
 *
 * @param stream the object's bytes
 * @param sizeBytes the object's size in bytes
 * @param filename the object's own name in storage, such as {@code {attemptId}.csv}; not the
 *     user's filename, which Storage never keeps (downloads use the safe filename from PostgreSQL)
 */
public record StorageReadResult(InputStream stream, long sizeBytes, String filename) implements AutoCloseable {

    public StorageReadResult {
        Objects.requireNonNull(stream, "stream");
        Checks.requireNonNegative(sizeBytes, "sizeBytes");
        Checks.requireNotBlank(filename, "filename");
    }

    /** Closes the stream. */
    @Override
    public void close() throws IOException {
        stream.close();
    }
}
