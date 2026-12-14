package io.github.rakshitsharma0402.dataorbit.processing.api;

import java.io.IOException;
import java.io.InputStream;

/**
 * A table written in an output format to the session's scratch space. It stays readable until the
 * session closes.
 */
public interface ExportedTable {

    /** The format ID it was written in. */
    String formatId();

    /** Its size in bytes. */
    long sizeBytes();

    /** Opens the written bytes; the caller closes the stream. */
    InputStream open() throws IOException;
}
