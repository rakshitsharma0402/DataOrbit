package io.github.rakshitsharma0402.dataorbit.extensions.api;

import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

/**
 * An open source of bytes. The caller reads and closes it; a connector never writes DataOrbit tables
 * or storage itself (specification 02, section 2.6).
 *
 * @param content     the bytes
 * @param sourceLabel a safe label of where they came from, for lineage (never a path or secret)
 */
public record SourceStream(InputStream content, String sourceLabel) implements AutoCloseable {

    public SourceStream {
        Objects.requireNonNull(content, "content");
        Objects.requireNonNull(sourceLabel, "sourceLabel");
    }

    @Override
    public void close() throws IOException {
        content.close();
    }
}
