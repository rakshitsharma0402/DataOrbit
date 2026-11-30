package io.github.rakshitsharma0402.dataorbit.experiment.csv;

import de.siegmar.fastcsv.reader.AbstractBaseCsvCallbackHandler;
import de.siegmar.fastcsv.reader.CommentStrategy;
import de.siegmar.fastcsv.reader.CsvParseException;
import de.siegmar.fastcsv.reader.CsvReader;
import io.github.rakshitsharma0402.dataorbit.experiment.csv.StrictUtf8Reader.EncodingFailure;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * FastCSV 4.x behind the common contract.
 *
 * <p>Library settings: comma, double quote, no comments, empty lines reported, field-count mismatch
 * left to the adapter, no characters allowed after a closing quote, unclosed quotes rejected, no
 * trimming around quotes, BOM handled by {@link StrictUtf8Reader}. {@code maxBufferSize} bounds one
 * field's raw characters, so a runaway field stops before memory grows. The buffer must hold the part
 * of a field read so far plus one read chunk ({@value #READ_CHUNK} chars), and a quoted field's raw
 * length is at most twice its decoded length plus two quotes; one more char covers the lookahead after
 * a closing quote. So the cap is {@code 2 × maxFieldUtf16Units + 3 + 8192}, and exceeding it proves the
 * decoded field exceeds maxFieldUtf16Units.
 *
 * <p>Adapter, in the callback handler, per field as it is tokenized: field units, running record
 * source bytes, field count, and a double quote inside an unquoted field.
 */
public final class FastCsvCandidate implements Candidate {

    /** FastCSV's read chunk (StrictCsvParser.CsvBuffer.DEFAULT_READ_SIZE in 4.4.1). */
    static final int READ_CHUNK = 8192;

    @Override
    public String name() {
        return "FastCSV";
    }

    @Override
    public String version() {
        return "4.4.1";
    }

    @Override
    public Map<Rule, Enforcement> enforcement() {
        Map<Rule, Enforcement> map = new EnumMap<>(Rule.class);
        map.put(Rule.ENCODING, Enforcement.ADAPTER);
        map.put(Rule.BOM, Enforcement.ADAPTER);
        map.put(Rule.LINE_SEPARATORS, Enforcement.LIBRARY);
        map.put(Rule.LINE_NUMBERS, Enforcement.LIBRARY);
        map.put(Rule.BLANK_LINES, Enforcement.ADAPTER);
        map.put(Rule.QUOTED_FIELDS, Enforcement.LIBRARY);
        map.put(Rule.QUOTE_CLOSING, Enforcement.LIBRARY);
        map.put(Rule.QUOTE_IN_UNQUOTED_FIELD, Enforcement.ADAPTER);
        map.put(Rule.HEADER_KEYS, Enforcement.ADAPTER);
        map.put(Rule.COLUMN_COUNT, Enforcement.ADAPTER);
        map.put(Rule.FIELD_LIMIT, Enforcement.ADAPTER);
        map.put(Rule.RECORD_LIMIT, Enforcement.ADAPTER);
        map.put(Rule.COLUMN_LIMIT, Enforcement.ADAPTER);
        map.put(Rule.ISSUE_BUDGET, Enforcement.ADAPTER);
        map.put(Rule.READ_FAILURE, Enforcement.ADAPTER);
        return map;
    }

    @Override
    public Result validate(InputStream source, Limits limits, RecordObserver observer) throws IOException {
        Validation validation = new Validation(limits, observer);
        Handler handler = new Handler(limits, validation);
        try (StrictUtf8Reader reader = new StrictUtf8Reader(source);
                CsvReader<Parsed> csv = CsvReader.builder()
                        .fieldSeparator(',')
                        .quoteCharacter('"')
                        .commentStrategy(CommentStrategy.NONE)
                        .skipEmptyLines(false)
                        .allowExtraFields(true)
                        .allowMissingFields(true)
                        .allowExtraCharsAfterClosingQuote(false)
                        .allowUnclosedQuote(false)
                        .trimWhitespacesAroundQuotes(false)
                        .detectBomHeader(false)
                        .maxBufferSize(2 * limits.maxFieldUtf16Units() + 3 + READ_CHUNK)
                        .build(handler, reader)) {
            for (Parsed record : csv) {
                if (!validation.record(record.line, record.fieldCount, record.blank, record.fields)) {
                    break;
                }
            }
        } catch (UncheckedIOException e) {
            if (e.getCause() instanceof EncodingFailure failure) {
                validation.fatal(Code.INVALID_ENCODING, failure.line());
            } else {
                throw e.getCause();
            }
        } catch (CsvParseException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Stop stop) {
                validation.fatal(stop.code, stop.line);
            } else if (cause instanceof EncodingFailure failure) {
                validation.fatal(Code.INVALID_ENCODING, failure.line());
            } else if (cause instanceof IOException io) {
                throw io;
            } else if (String.valueOf(e.getMessage()).contains("maximum buffer size")) {
                // More than 2 × maxFieldUtf16Units + 3 raw characters of one field were buffered, so its
                // decoded length exceeds maxFieldUtf16Units.
                validation.fatal(Code.FIELD_TOO_LARGE, handler.line);
            } else {
                validation.fatal(Code.MALFORMED_CSV, handler.line);
            }
        }
        return validation.finish();
    }

    /** One parsed record, without field strings unless they are needed. */
    record Parsed(long line, int fieldCount, boolean blank, List<String> fields) {}

    /** A fatal condition raised from inside tokenization. */
    static final class Stop extends RuntimeException {
        final Code code;
        final long line;

        Stop(Code code, long line) {
            super(code + " at line " + line, null, false, false);
            this.code = code;
            this.line = line;
        }
    }

    private static final class Handler extends AbstractBaseCsvCallbackHandler<Parsed> {
        private final Limits limits;
        private final Validation validation;
        long line;
        private long recordBytes;
        private boolean empty;
        private boolean firstFieldBlank;
        private List<String> fields;

        Handler(Limits limits, Validation validation) {
            this.limits = limits;
            this.validation = validation;
        }

        @Override
        protected void handleBegin(long startingLineNumber) {
            line = startingLineNumber;
            recordBytes = 0;
            empty = false;
            firstFieldBlank = false;
            fields = validation.wantsFields() ? new ArrayList<>() : null;
        }

        @Override
        protected void handleField(int index, char[] buf, int offset, int len, boolean quoted) {
            if (index + 1 > limits.maxColumns()) {
                throw new Stop(Code.TOO_MANY_COLUMNS, line);
            }
            int quotesInValue = 0;
            for (int i = offset; i < offset + len; i++) {
                if (buf[i] == '"') {
                    if (!quoted) {
                        throw new Stop(Code.MALFORMED_CSV, line);
                    }
                    quotesInValue++;
                }
            }
            if (len > limits.maxFieldUtf16Units()) {
                throw new Stop(Code.FIELD_TOO_LARGE, line);
            }
            // Source bytes: the decoded text, plus both quotes and one extra byte per doubled quote
            // when quoted, plus the separating comma.
            recordBytes += Validation.utf8Length(buf, offset, len)
                    + (quoted ? 2 + quotesInValue : 0)
                    + (index > 0 ? 1 : 0);
            if (recordBytes > limits.maxRecordSourceBytes()) {
                throw new Stop(Code.RECORD_TOO_LARGE, line);
            }
            if (index == 0) {
                firstFieldBlank = !quoted && Validation.isHorizontalWhitespace(buf, offset, len);
            }
            if (fields != null) {
                fields.add(new String(buf, offset, len));
            }
        }

        @Override
        protected void handleEmpty() {
            empty = true;
        }

        @Override
        protected Parsed buildRecord() {
            int count = empty ? 0 : getFieldCount();
            boolean blank = empty || (count == 1 && firstFieldBlank);
            return new Parsed(line, count, blank, fields == null ? List.of() : List.copyOf(fields));
        }
    }
}
