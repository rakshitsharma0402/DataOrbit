package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.csv;

import de.siegmar.fastcsv.reader.AbstractBaseCsvCallbackHandler;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.CsvValidationPolicy;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationIssueCode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * FastCSV callback that checks every field the moment it is tokenized, before any {@code String} or
 * list is built for it (handbook chapter 08, ADR-0004). In this order: column limit, a quote inside
 * an unquoted field, field length in UTF-16 units, and the running total of the record's UTF-8 source
 * bytes. A violation stops tokenization with {@link Stop}.
 */
final class StrictCsvHandler extends AbstractBaseCsvCallbackHandler<StrictCsvHandler.Parsed> {

    /**
     * One tokenized record.
     *
     * @param line the one-based physical line where the record begins
     * @param fieldCount the number of fields, including empty and trailing empty ones
     * @param blank whether it is an ignorable line
     * @param fields the field values, only when they were asked for; otherwise empty
     */
    record Parsed(long line, int fieldCount, boolean blank, List<String> fields) {}

    /** A limit or syntax violation found during tokenization. */
    static final class Stop extends RuntimeException {
        private final ValidationIssueCode code;
        private final long line;

        Stop(ValidationIssueCode code, long line) {
            super(code + " at line " + line, null, false, false);
            this.code = code;
            this.line = line;
        }

        ValidationIssueCode code() {
            return code;
        }

        long line() {
            return line;
        }
    }

    private final long maxFieldUnits;
    private final long maxRecordBytes;
    private final int maxColumns;
    private final BooleanSupplier wantsFields;

    private long line;
    private long recordBytes;
    private boolean empty;
    private boolean firstFieldBlank;
    private List<String> fields;
    /** Fields of the last record with values, to size the next record's list. */
    private int lastFieldCount = 10;

    /**
     * @param wantsFields asked at the start of each record: whether its field values are needed
     *     (the header, or a test observer); data values are otherwise never turned into strings
     */
    StrictCsvHandler(CsvValidationPolicy policy, BooleanSupplier wantsFields) {
        this.maxFieldUnits = policy.maxFieldUtf16CodeUnits();
        this.maxRecordBytes = policy.maxRecordBytes();
        this.maxColumns = policy.maxColumns();
        this.wantsFields = wantsFields;
    }

    /** The line where the record being tokenized began. */
    long line() {
        return line;
    }

    @Override
    protected void handleBegin(long startingLineNumber) {
        line = startingLineNumber;
        recordBytes = 0;
        empty = false;
        firstFieldBlank = false;
        fields = wantsFields.getAsBoolean() ? new ArrayList<>(lastFieldCount) : null;
    }

    @Override
    protected void handleField(int index, char[] buffer, int offset, int length, boolean quoted) {
        if (index >= maxColumns) {
            throw new Stop(ValidationIssueCode.TOO_MANY_COLUMNS, line);
        }
        int quotesInValue = 0;
        for (int i = offset; i < offset + length; i++) {
            if (buffer[i] == '"') {
                if (!quoted) {
                    throw new Stop(ValidationIssueCode.MALFORMED_CSV, line);
                }
                quotesInValue++;
            }
        }
        if (length > maxFieldUnits) {
            throw new Stop(ValidationIssueCode.FIELD_TOO_LARGE, line);
        }
        // Source bytes: the decoded text, plus both quotes and one more byte per doubled quote when
        // quoted, plus the comma before every field but the first.
        recordBytes += utf8Length(buffer, offset, length) + (quoted ? 2 + quotesInValue : 0) + (index > 0 ? 1 : 0);
        if (recordBytes > maxRecordBytes) {
            throw new Stop(ValidationIssueCode.RECORD_TOO_LARGE, line);
        }
        if (index == 0) {
            firstFieldBlank = !quoted && isHorizontalWhitespace(buffer, offset, length);
        }
        if (fields != null) {
            fields.add(new String(buffer, offset, length));
        }
    }

    @Override
    protected void handleEmpty() {
        empty = true;
    }

    @Override
    protected Parsed buildRecord() {
        int count = empty ? 0 : getFieldCount();
        // The reader drops whitespace-only lines; the second test is a safeguard.
        boolean blank = empty || (count == 1 && firstFieldBlank);
        if (fields == null) {
            return new Parsed(line, count, blank, List.of());
        }
        lastFieldCount = Math.max(1, fields.size());
        // A new list per record, never changed after this, so an unmodifiable view needs no copy.
        return new Parsed(line, count, blank, Collections.unmodifiableList(fields));
    }

    /** UTF-8 length of text decoded from valid UTF-8 (so it has no lone surrogates). */
    static long utf8Length(char[] chars, int offset, int length) {
        long bytes = 0;
        for (int i = offset; i < offset + length; i++) {
            char c = chars[i];
            if (c < 0x80) {
                bytes += 1;
            } else if (c < 0x800) {
                bytes += 2;
            } else if (Character.isHighSurrogate(c)) {
                bytes += 4;
                i++;
            } else {
                bytes += 3;
            }
        }
        return bytes;
    }

    private static boolean isHorizontalWhitespace(char[] chars, int offset, int length) {
        for (int i = offset; i < offset + length; i++) {
            if (chars[i] != ' ' && chars[i] != '\t') {
                return false;
            }
        }
        return true;
    }
}
