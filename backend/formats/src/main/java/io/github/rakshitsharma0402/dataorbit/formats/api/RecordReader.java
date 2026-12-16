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

    /**
     * Whether {@link #next(FieldSink)} is available: the reader's records are text values under the
     * same names (CSV). Callers that load many records use it to avoid building a map per record.
     */
    default boolean readsText() {
        return false;
    }

    /**
     * Reads the next record like {@link #next()} and hands it to {@code sink} as its field names and
     * text values, in file order (the same names and values {@link #next()} would give). The sink must
     * not keep the lists.
     *
     * @return {@code false} at the end of the file
     * @throws UnsupportedOperationException if {@link #readsText()} is {@code false}
     */
    default boolean next(FieldSink sink) throws IOException {
        throw new UnsupportedOperationException("not a text record reader");
    }
}
