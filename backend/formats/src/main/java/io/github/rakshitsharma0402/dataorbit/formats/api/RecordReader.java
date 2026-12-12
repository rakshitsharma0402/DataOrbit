package io.github.rakshitsharma0402.dataorbit.formats.api;

import java.io.Closeable;
import java.io.IOException;
import java.util.Optional;

/**
 * Reads the records of one file in order, one at a time; closing it closes the stream it was given.
 * Readers are for files that passed {@link DataFormatProvider#validate}: a reader stops with
 * {@link FormatException} at the first problem instead of reporting it.
 */
public interface RecordReader extends Closeable {

    /** The next record, or empty at the end of the file. */
    Optional<DataRecord> next() throws IOException;
}
