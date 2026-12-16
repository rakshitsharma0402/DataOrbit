package io.github.rakshitsharma0402.dataorbit.formats.api;

import java.util.List;

/**
 * Receives the text records of a file while its provider validates it (see
 * {@link DataFormatProvider#validate(java.io.InputStream, FormatOptions, FieldSink)}): the same values,
 * by the same names and with the same line, that {@link RecordReader} would return as a
 * {@link DataRecord}, without building one per record.
 */
@FunctionalInterface
public interface FieldSink {

    /**
     * One data record.
     *
     * @param line   the one-based line where the record begins
     * @param names  the field names, the same list for every record of the file
     * @param values the values in the order of {@code names}; valid only during the call, never kept
     */
    void record(long line, List<String> names, List<String> values);
}
