package io.github.rakshitsharma0402.dataorbit.formats.infrastructure;

import de.siegmar.fastcsv.reader.CommentStrategy;
import de.siegmar.fastcsv.reader.CsvParseException;
import de.siegmar.fastcsv.reader.CsvReader;
import de.siegmar.fastcsv.reader.CsvRecord;
import io.github.rakshitsharma0402.dataorbit.formats.api.DataFormatProvider;
import io.github.rakshitsharma0402.dataorbit.formats.api.DataRecord;
import io.github.rakshitsharma0402.dataorbit.formats.api.FieldSink;
import io.github.rakshitsharma0402.dataorbit.formats.api.FormatException;
import io.github.rakshitsharma0402.dataorbit.formats.api.FormatIssue;
import io.github.rakshitsharma0402.dataorbit.formats.api.FormatOptions;
import io.github.rakshitsharma0402.dataorbit.formats.api.FormatReport;
import io.github.rakshitsharma0402.dataorbit.formats.api.IssueSeverity;
import io.github.rakshitsharma0402.dataorbit.formats.api.RecordReader;
import io.github.rakshitsharma0402.dataorbit.formats.domain.SchemaBuilder;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.CsvValidationPolicy;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationIssue;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationIssueCode;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationOutcome;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.ValidationResult;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.csv.CsvDialect;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.csv.StrictCsvFileValidator;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PushbackReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * CSV: the strict V1 validator (handbook chapter 08) with a declared dialect (v2 book 5.4). Options:
 * {@code delimiter} ({@code ,} default, {@code ;}, {@code |}, {@code tab}) and {@code comments}
 * ({@code none} default, {@code hash} for leading {@code #} lines). The schema has the header's names
 * in order, typed from the values.
 */
public final class CsvFormatProvider implements DataFormatProvider {

    public static final String FORMAT_ID = "csv";
    static final String DELIMITER = "delimiter";
    static final String COMMENTS = "comments";
    private static final Map<String, Character> DELIMITERS = Map.of(",", ',', ";", ';', "|", '|', "tab", '\t');
    private static final int SUGGESTION_LINES = 20;

    private final CsvValidationPolicy policy;

    public CsvFormatProvider(CsvValidationPolicy policy) {
        this.policy = Objects.requireNonNull(policy, "policy");
    }

    @Override
    public String formatId() {
        return FORMAT_ID;
    }

    @Override
    public Set<String> fileExtensions() {
        return Set.of("csv", "tsv", "txt");
    }

    @Override
    public FormatOptions options(Map<String, String> declared) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put(DELIMITER, ",");
        values.put(COMMENTS, "none");
        for (Map.Entry<String, String> option : declared.entrySet()) {
            String value = option.getValue();
            switch (option.getKey()) {
                case DELIMITER -> {
                    if (!DELIMITERS.containsKey(value)) {
                        throw new IllegalArgumentException("delimiter must be one of , ; | tab");
                    }
                    values.put(DELIMITER, value);
                }
                case COMMENTS -> {
                    if (!value.equals("none") && !value.equals("hash")) {
                        throw new IllegalArgumentException("comments must be none or hash");
                    }
                    values.put(COMMENTS, value);
                }
                default -> throw new IllegalArgumentException("unknown CSV option " + safeName(option.getKey()));
            }
        }
        return new FormatOptions(values);
    }

    /** The dialect of normalized options. */
    static CsvDialect dialect(FormatOptions options) {
        Character delimiter = DELIMITERS.get(options.values().getOrDefault(DELIMITER, ","));
        if (delimiter == null) {
            throw new IllegalArgumentException("delimiter must be one of , ; | tab");
        }
        return new CsvDialect(delimiter, "hash".equals(options.values().get(COMMENTS)));
    }

    /**
     * Suggests a dialect: leading {@code #} lines mean {@code comments=hash}; the delimiter is the
     * candidate that appears outside quotes the same number of times, at least once, on the first
     * content lines, preferring the most frequent; otherwise comma.
     */
    @Override
    public FormatOptions suggest(byte[] head) {
        String text = new String(head, 0, Math.min(head.length, DETECTION_BYTES), StandardCharsets.UTF_8);
        if (text.startsWith("﻿")) {
            text = text.substring(1);
        }
        String[] lines = text.split("\r\n|\r|\n", -1);
        int first = 0;
        boolean comments = false;
        while (first < lines.length && (lines[first].isBlank() || lines[first].startsWith("#"))) {
            comments |= lines[first].startsWith("#");
            first++;
        }
        // The last piece may be cut off by the head limit; use it only if it is the whole file.
        int last = head.length >= DETECTION_BYTES ? lines.length - 1 : lines.length;
        String best = ",";
        int bestCount = 0;
        for (Map.Entry<String, Character> candidate : DELIMITERS.entrySet()) {
            int count = -1;
            boolean consistent = true;
            int used = 0;
            for (int i = first; i < last && used < SUGGESTION_LINES; i++) {
                if (lines[i].isBlank()) {
                    continue;
                }
                int c = countOutsideQuotes(lines[i], candidate.getValue());
                if (count < 0) {
                    count = c;
                } else if (c != count) {
                    consistent = false;
                    break;
                }
                used++;
            }
            if (consistent && count > bestCount) {
                best = candidate.getKey();
                bestCount = count;
            }
        }
        return new FormatOptions(Map.of(DELIMITER, best, COMMENTS, comments ? "hash" : "none"));
    }

    private static int countOutsideQuotes(String line, char delimiter) {
        int count = 0;
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                quoted = !quoted;
            } else if (c == delimiter && !quoted) {
                count++;
            }
        }
        return count;
    }

    @Override
    public FormatReport validate(InputStream content, FormatOptions options) throws IOException {
        return validate(content, options, null);
    }

    @Override
    public boolean readsRecordsWhileValidating() {
        return true;
    }

    /**
     * One pass: the strict validator decodes each record once; the schema and, when asked, the record
     * consumer see the same decoded fields. A record whose field count differs from the header is
     * neither typed nor handed on (the file is invalid then).
     */
    @Override
    @SuppressWarnings("unchecked")
    public FormatReport validate(InputStream content, FormatOptions options,
            FieldSink records) throws IOException {
        Objects.requireNonNull(content, "content");
        CsvDialect dialect = dialect(options);
        SchemaBuilder schema = new SchemaBuilder();
        String[][] header = new String[1][];
        List<String>[] headerList = new List[1];
        int[][] positions = new int[1][];
        ValidationResult result = StrictCsvFileValidator.validateStream(policy, UUID.randomUUID(), content, dialect,
                (line, fields) -> {
                    if (header[0] == null) {
                        header[0] = fields.toArray(String[]::new);
                        headerList[0] = List.of(header[0]);
                        positions[0] = new int[header[0].length];
                        for (int i = 0; i < header[0].length; i++) {
                            positions[0][i] = schema.field(header[0][i]);
                        }
                        return;
                    }
                    if (fields.size() == header[0].length) {
                        for (int i = 0; i < fields.size(); i++) {
                            schema.textValueAt(positions[0][i], fields.get(i));
                        }
                        // Every header name has a value, so no field becomes nullable by absence.
                        schema.endFullRecord();
                        if (records != null) {
                            records.record(line, headerList[0], fields);
                        }
                    }
                });
        List<FormatIssue> issues = result.issues().stream().map(CsvFormatProvider::issue).toList();
        boolean valid = result.outcome() == ValidationOutcome.VALID;
        long recordCount = schema.records();
        return new FormatReport(valid, issues, result.issuesTruncated(), recordCount,
                valid ? Optional.of(schema.build()) : Optional.empty());
    }

    static FormatIssue issue(ValidationIssue issue) {
        return new FormatIssue(issue.code().name(),
                issue.severity().name().equals("ERROR") ? IssueSeverity.ERROR : IssueSeverity.WARNING,
                issue.message(), issue.lineNumber());
    }

    @Override
    public RecordReader openReader(InputStream content, FormatOptions options) throws IOException {
        Objects.requireNonNull(content, "content");
        CsvDialect dialect = dialect(options);
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        PushbackReader reader = new PushbackReader(new InputStreamReader(content, decoder), 1);
        long skippedLines;
        try {
            skippedLines = skipPreamble(reader, dialect.leadingCommentLines());
        } catch (IOException | RuntimeException e) {
            reader.close();
            throw e;
        }
        return new CsvRecordReader(reader, dialect, skippedLines);
    }

    /** Skips a BOM and, when comments are allowed, leading blank and {@code #} lines; returns lines skipped. */
    private static long skipPreamble(PushbackReader reader, boolean comments) throws IOException {
        int c = reader.read();
        if (c != '﻿' && c != -1) {
            reader.unread(c);
        }
        if (!comments) {
            return 0;
        }
        long lines = 0;
        while (true) {
            c = reader.read();
            if (c == '#') {
                do {
                    c = reader.read();
                } while (c != -1 && c != '\n' && c != '\r');
            }
            if (c == '\r') {
                lines++;
                int next = reader.read();
                if (next != '\n' && next != -1) {
                    reader.unread(next);
                }
            } else if (c == '\n') {
                lines++;
            } else {
                if (c != -1) {
                    reader.unread(c);
                }
                return lines;
            }
        }
    }

    private static String safeName(String name) {
        return name.matches("[A-Za-z0-9_-]{1,32}") ? name : "(invalid name)";
    }

    /** Header first, then one {@link DataRecord} per data record, by header name. */
    private static final class CsvRecordReader implements RecordReader {

        private final CsvReader<CsvRecord> csv;
        private final Iterator<CsvRecord> records;
        private final long lineOffset;
        private List<String> header;

        CsvRecordReader(Reader reader, CsvDialect dialect, long lineOffset) {
            this.csv = CsvReader.builder()
                    .fieldSeparator(dialect.delimiter())
                    .quoteCharacter('"')
                    .commentStrategy(CommentStrategy.NONE)
                    .skipEmptyLines(true)
                    .allowExtraFields(true)
                    .allowMissingFields(true)
                    .detectBomHeader(false)
                    .ofCsvRecord(reader);
            this.records = csv.iterator();
            this.lineOffset = lineOffset;
        }

        @Override
        public Optional<DataRecord> next() throws IOException {
            CsvRecord record = nextRecord();
            if (record == null) {
                return Optional.empty();
            }
            Map<String, Object> values = new LinkedHashMap<>();
            for (int i = 0; i < header.size(); i++) {
                values.put(header.get(i), record.getField(i));
            }
            return Optional.of(new DataRecord(record.getStartingLineNumber() + lineOffset, values));
        }

        @Override
        public boolean readsText() {
            return true;
        }

        @Override
        public boolean next(FieldSink sink) throws IOException {
            CsvRecord record = nextRecord();
            if (record == null) {
                return false;
            }
            sink.record(record.getStartingLineNumber() + lineOffset, header, record.getFields());
            return true;
        }

        /** The next data record, with as many fields as the header, or {@code null} at the end. */
        private CsvRecord nextRecord() throws IOException {
            try {
                if (header == null) {
                    Optional<CsvRecord> first = nextContent();
                    if (first.isEmpty()) {
                        return null;
                    }
                    header = List.copyOf(first.get().getFields());
                }
                Optional<CsvRecord> next = nextContent();
                if (next.isEmpty()) {
                    return null;
                }
                CsvRecord record = next.get();
                if (record.getFieldCount() != header.size()) {
                    throw new FormatException(CsvFormatProvider.issue(ValidationIssue.of(
                            ValidationIssueCode.INCONSISTENT_COLUMNS, record.getStartingLineNumber() + lineOffset)));
                }
                return record;
            } catch (UncheckedIOException e) {
                throw e.getCause();
            } catch (CsvParseException e) {
                throw new FormatException(CsvFormatProvider.issue(ValidationIssue.of(ValidationIssueCode.MALFORMED_CSV)));
            }
        }

        /** The next record that is not a blank line (only spaces and tabs), as the validator treats them. */
        private Optional<CsvRecord> nextContent() {
            while (records.hasNext()) {
                CsvRecord record = records.next();
                if (record.getFieldCount() == 1 && record.getField(0).chars().allMatch(c -> c == ' ' || c == '\t')) {
                    continue;
                }
                return Optional.of(record);
            }
            return Optional.empty();
        }

        @Override
        public void close() throws IOException {
            csv.close();
        }
    }
}
