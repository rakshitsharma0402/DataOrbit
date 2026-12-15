package io.github.rakshitsharma0402.dataorbit.delivery.api;

import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

/**
 * Bytes to send, already verified against their recorded size and SHA-256. The caller streams and
 * closes them outside any transaction.
 *
 * @param stream    the bytes
 * @param sizeBytes their size
 * @param sha256    their SHA-256
 * @param filename  a safe file name
 */
public record Download(InputStream stream, long sizeBytes, String sha256, String filename) implements AutoCloseable {

    public Download {
        Objects.requireNonNull(stream, "stream");
        Objects.requireNonNull(sha256, "sha256");
        Objects.requireNonNull(filename, "filename");
    }

    @Override
    public void close() throws IOException {
        stream.close();
    }
}
