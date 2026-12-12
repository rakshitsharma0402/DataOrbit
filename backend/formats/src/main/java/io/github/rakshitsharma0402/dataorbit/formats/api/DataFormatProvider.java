package io.github.rakshitsharma0402.dataorbit.formats.api;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.Set;

/**
 * One data format (v2 book 4.5 and 5.4; specification 02, section 2.3). A provider is pure: it reads
 * only the stream it is given and closes it, holds no database access, never receives a path or a
 * storage reference, and keeps memory bounded by its limits whatever the file size.
 */
public interface DataFormatProvider {

    /** {@code csv}, {@code json}, {@code jsonl} or {@code parquet}. */
    String formatId();

    /** The lowercase file name extensions this format is recognized by, without the dot. */
    Set<String> fileExtensions();

    /**
     * Checks and normalizes declared options.
     *
     * @throws IllegalArgumentException with a safe message if an option is unknown or invalid
     */
    FormatOptions options(Map<String, String> declared);

    /**
     * Suggests options from the start of a file (the CSV dialect). The caller passes at most
     * {@link #DETECTION_BYTES} bytes; the suggestion is never applied without being declared.
     */
    FormatOptions suggest(byte[] head);

    /**
     * Reads the whole stream and reports whether it matches the format and options, with the
     * detected schema of a valid file. Closes the stream.
     *
     * @throws IOException if the stream cannot be read; never reported as an invalid file
     */
    FormatReport validate(InputStream content, FormatOptions options) throws IOException;

    /** Opens a reader over a stream; closing the reader closes the stream. */
    RecordReader openReader(InputStream content, FormatOptions options) throws IOException;

    /** How many leading bytes {@link #suggest} looks at. */
    int DETECTION_BYTES = 64 * 1024;
}
