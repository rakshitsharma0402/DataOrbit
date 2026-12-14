package io.github.rakshitsharma0402.dataorbit.processing.api;

import io.github.rakshitsharma0402.dataorbit.formats.api.RecordReader;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/**
 * One session of the transformation engine: named tables, built from inputs and from each other.
 * Table names are node IDs and input aliases ({@code [a-z][a-z0-9_]*}). Not thread safe, except
 * {@link #interrupt()}, which another thread may call to stop the running statement. Closing the
 * session removes its scratch directory.
 */
public interface TransformationSession extends AutoCloseable {

    /**
     * Creates an empty table with the given columns, for planning: operations applied to empty
     * tables report unknown columns without reading any data.
     */
    void createEmpty(String table, List<TableColumn> columns) throws TransformationException;

    /**
     * Loads a Parquet file (closing the stream) as a table with its own column types.
     *
     * @throws IOException for a stream that cannot be read or is larger than the processing limit
     */
    void loadParquet(String table, InputStream content) throws IOException, TransformationException;

    /**
     * Loads records (closing the reader) as a table. Each column gets the type of its schema field
     * when every value converts to it, and stays text otherwise; nested values are kept as JSON.
     *
     * @param columns the input's schema, in order; values of other keys are ignored
     */
    void loadRecords(String table, List<TableColumn> columns, RecordReader records)
            throws IOException, TransformationException;

    /**
     * Creates {@code target} from the {@code sources} by a native operation.
     *
     * @return the columns of the new table
     */
    List<TableColumn> apply(String target, List<String> sources, NativeOperation operation)
            throws TransformationException;

    /** Makes {@code target} another name for {@code source}, without copying. */
    void alias(String target, String source) throws TransformationException;

    /** The columns of a table. */
    List<TableColumn> columns(String table) throws TransformationException;

    /** The number of rows of a table. */
    long rowCount(String table) throws TransformationException;

    /**
     * Reads a table's rows in order as records (line = row number from 1). Values are Java values:
     * strings, numbers, booleans, dates and times, and nested values as JSON text.
     */
    RecordReader read(String table) throws TransformationException;

    /**
     * Writes a table in an output format ({@code csv} with a header, {@code json} as one array,
     * {@code jsonl}, {@code parquet}) to the scratch space.
     */
    ExportedTable export(String table, String formatId) throws TransformationException;

    /** Asks the running statement to stop; it then fails with {@code INTERRUPTED}. */
    void interrupt();

    @Override
    void close() throws IOException;
}
