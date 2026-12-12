package io.github.rakshitsharma0402.dataorbit.formats.infrastructure;

import io.github.rakshitsharma0402.dataorbit.formats.api.DataFormatProvider;
import io.github.rakshitsharma0402.dataorbit.formats.api.DataRecord;
import io.github.rakshitsharma0402.dataorbit.formats.api.FieldType;
import io.github.rakshitsharma0402.dataorbit.formats.api.FormatException;
import io.github.rakshitsharma0402.dataorbit.formats.api.FormatOptions;
import io.github.rakshitsharma0402.dataorbit.formats.api.FormatReport;
import io.github.rakshitsharma0402.dataorbit.formats.api.RecordReader;
import io.github.rakshitsharma0402.dataorbit.formats.domain.SchemaBuilder;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.JsonIssues.Code;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.ObjectReadContext;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.exc.StreamConstraintsException;
import tools.jackson.core.json.JsonFactory;

/**
 * JSON and JSON Lines on Jackson's streaming parser. A JSON file holds one array of objects (each
 * element a record) or a single object (one record); a JSON Lines file holds one object per line,
 * blank lines ignored. Tokens are checked as they stream: no record is built as a tree while
 * validating, string and name lengths, nesting depth and record bytes are limited
 * ({@link JsonLimits}), and duplicate field names are rejected. The schema has the top-level field
 * names in the order they first appear; nested objects and arrays are typed {@code OBJECT} and
 * {@code ARRAY}. The content must be UTF-8.
 */
public final class JsonFormatProvider implements DataFormatProvider {

    private final boolean lines;
    private final JsonLimits limits;
    private final JsonFactory factory;

    private JsonFormatProvider(boolean lines, JsonLimits limits) {
        this.lines = lines;
        this.limits = Objects.requireNonNull(limits, "limits");
        this.factory = JsonFactory.builder()
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .streamReadConstraints(StreamReadConstraints.builder()
                        .maxNestingDepth(limits.maxNestingDepth())
                        .maxStringLength(limits.maxStringChars())
                        .maxNameLength(limits.maxStringChars())
                        .maxNumberLength(Math.min(limits.maxStringChars(), 10_000))
                        .build())
                .build();
    }

    /** The {@code json} provider: one array of objects, or one object. */
    public static JsonFormatProvider json(JsonLimits limits) {
        return new JsonFormatProvider(false, limits);
    }

    /** The {@code jsonl} provider: one object per line. */
    public static JsonFormatProvider jsonLines(JsonLimits limits) {
        return new JsonFormatProvider(true, limits);
    }

    @Override
    public String formatId() {
        return lines ? "jsonl" : "json";
    }

    @Override
    public Set<String> fileExtensions() {
        return lines ? Set.of("jsonl", "ndjson") : Set.of("json");
    }

    @Override
    public FormatOptions options(Map<String, String> declared) {
        if (!declared.isEmpty()) {
            throw new IllegalArgumentException(formatId() + " has no options");
        }
        return FormatOptions.NONE;
    }

    @Override
    public FormatOptions suggest(byte[] head) {
        return FormatOptions.NONE;
    }

    @Override
    public FormatReport validate(InputStream content, FormatOptions options) throws IOException {
        Objects.requireNonNull(content, "content");
        JsonIssues issues = new JsonIssues(limits.maxReportedIssues());
        SchemaBuilder schema = new SchemaBuilder();
        try (InputStream in = content) {
            if (lines) {
                validateLines(in, issues, schema);
            } else {
                validateDocument(in, issues, schema);
            }
        }
        if (!issues.hasError() && schema.records() == 0) {
            issues.add(Code.NO_DATA_RECORDS, null);
        }
        boolean valid = !issues.hasError();
        return new FormatReport(valid, issues.list(), issues.truncated(), schema.records(),
                valid ? Optional.of(schema.build()) : Optional.empty());
    }

    // ---- JSON: one document ----

    private void validateDocument(InputStream in, JsonIssues issues, SchemaBuilder schema) throws IOException {
        try (JsonParser parser = factory.createParser(ObjectReadContext.empty(), in)) {
            try {
                readDocument(parser, issues, schema);
            } catch (StreamConstraintsException e) {
                issues.add(constraint(e), line(parser));
            } catch (RecordTooLarge e) {
                issues.add(Code.RECORD_TOO_LARGE, e.line);
            } catch (JacksonException e) {
                rethrowReadFailure(e);
                issues.add(duplicate(e) ? Code.DUPLICATE_FIELD : Code.MALFORMED_JSON, location(e));
            }
        } catch (JacksonException e) {
            rethrowReadFailure(e);
            issues.add(Code.MALFORMED_JSON, location(e));
        }
    }

    private void readDocument(JsonParser parser, JsonIssues issues, SchemaBuilder schema) {
            JsonToken first = next(parser);
            if (first == null) {
                issues.add(Code.EMPTY_FILE, null);
                return;
            }
            if (first == JsonToken.START_OBJECT) {
                if (!record(parser, schema, issues, parser.currentTokenLocation().getByteOffset())) {
                    return;
                }
            } else if (first == JsonToken.START_ARRAY) {
                JsonToken token;
                while ((token = next(parser)) != JsonToken.END_ARRAY) {
                    if (token == null) {
                        issues.add(Code.MALFORMED_JSON, line(parser));
                        return;
                    }
                    if (token != JsonToken.START_OBJECT) {
                        issues.add(Code.NOT_AN_OBJECT, line(parser));
                        if (token.isStructStart()) {
                            parser.skipChildren();
                        }
                        if (issues.full()) {
                            issues.markTruncated();
                            return;
                        }
                        continue;
                    }
                    if (!record(parser, schema, issues, parser.currentTokenLocation().getByteOffset())) {
                        return;
                    }
                }
            } else {
                issues.add(Code.NOT_AN_ARRAY, line(parser));
                return;
            }
            if (next(parser) != null) {
                issues.add(Code.TRAILING_CONTENT, line(parser));
            }
    }

    /**
     * Reads one object whose {@code START_OBJECT} is current, updating the schema.
     *
     * @return whether reading may go on
     */
    private boolean record(JsonParser parser, SchemaBuilder schema, JsonIssues issues, long startByte) {
        long line = line(parser);
        Set<String> seen = new HashSet<>();
        JsonToken token;
        while ((token = next(parser)) == JsonToken.PROPERTY_NAME) {
            String name = parser.currentName();
            if (seen.add(name) && !schema.has(name) && schema.fieldCount() >= limits.maxFields()) {
                issues.add(Code.TOO_MANY_FIELDS, line);
                return false;
            }
            JsonToken value = next(parser);
            schema.value(name, typeOf(parser, value));
            if (value != null && value.isStructStart()) {
                skipWithin(parser, startByte, issues, line);
            }
            if (tooLarge(parser, startByte)) {
                issues.add(Code.RECORD_TOO_LARGE, line);
                return false;
            }
        }
        if (token != JsonToken.END_OBJECT) {
            issues.add(Code.MALFORMED_JSON, line(parser));
            return false;
        }
        if (tooLarge(parser, startByte)) {
            issues.add(Code.RECORD_TOO_LARGE, line);
            return false;
        }
        schema.endRecord(seen);
        return true;
    }

    /** Skips a nested value token by token, so its size is checked as it streams. */
    private void skipWithin(JsonParser parser, long startByte, JsonIssues issues, long line) {
        int depth = 1;
        while (depth > 0) {
            JsonToken token = next(parser);
            if (token == null) {
                return;
            }
            if (token.isStructStart()) {
                depth++;
            } else if (token.isStructEnd()) {
                depth--;
            }
            if (tooLarge(parser, startByte)) {
                throw new RecordTooLarge(line);
            }
        }
    }

    private boolean tooLarge(JsonParser parser, long startByte) {
        long offset = parser.currentTokenLocation().getByteOffset();
        return startByte >= 0 && offset >= 0 && offset - startByte > limits.maxRecordBytes();
    }

    // ---- JSON Lines ----

    private void validateLines(InputStream in, JsonIssues issues, SchemaBuilder schema) throws IOException {
        BoundedLines reader = new BoundedLines(in, limits.maxRecordBytes());
        BoundedLines.Line line;
        while ((line = reader.next()) != null) {
            if (issues.full()) {
                issues.markTruncated();
                return;
            }
            if (line.tooLong()) {
                issues.add(Code.RECORD_TOO_LARGE, line.number());
                continue;
            }
            if (line.blank()) {
                continue;
            }
            validateLine(line, issues, schema);
        }
    }

    private void validateLine(BoundedLines.Line line, JsonIssues issues, SchemaBuilder schema) {
        try (JsonParser parser = factory.createParser(ObjectReadContext.empty(), line.bytes(), 0, line.length())) {
            JsonToken first = next(parser);
            if (first != JsonToken.START_OBJECT) {
                issues.add(first == null ? Code.MALFORMED_JSON : Code.NOT_AN_OBJECT, line.number());
                return;
            }
            if (!recordOfLine(parser, schema, issues, line.number())) {
                return;
            }
            if (next(parser) != null) {
                issues.add(Code.TRAILING_CONTENT, line.number());
            }
        } catch (StreamConstraintsException e) {
            issues.add(constraint(e), line.number());
        } catch (RecordTooLarge e) {
            issues.add(Code.RECORD_TOO_LARGE, line.number());
        } catch (JacksonException e) {
            issues.add(duplicate(e) ? Code.DUPLICATE_FIELD : Code.MALFORMED_JSON, line.number());
        }
    }

    private boolean recordOfLine(JsonParser parser, SchemaBuilder schema, JsonIssues issues, long lineNumber) {
        Set<String> seen = new HashSet<>();
        JsonToken token;
        List<Map.Entry<String, FieldType>> values = new ArrayList<>();
        while ((token = next(parser)) == JsonToken.PROPERTY_NAME) {
            String name = parser.currentName();
            seen.add(name);
            JsonToken value = next(parser);
            values.add(Map.entry(name, typeOf(parser, value)));
            if (value != null && value.isStructStart()) {
                parser.skipChildren();
            }
        }
        if (token != JsonToken.END_OBJECT) {
            issues.add(Code.MALFORMED_JSON, lineNumber);
            return false;
        }
        long newNames = seen.stream().filter(name -> !schema.has(name)).count();
        if (schema.fieldCount() + newNames > limits.maxFields()) {
            issues.add(Code.TOO_MANY_FIELDS, lineNumber);
            return false;
        }
        if (issues.hasError()) {
            return true; // an invalid file gets no schema; keep checking lines only
        }
        values.forEach(entry -> schema.value(entry.getKey(), entry.getValue()));
        schema.endRecord(seen);
        return true;
    }

    // ---- shared ----

    private static FieldType typeOf(JsonParser parser, JsonToken token) {
        if (token == null) {
            return FieldType.UNKNOWN;
        }
        return switch (token) {
            case VALUE_NULL -> FieldType.UNKNOWN;
            case VALUE_TRUE, VALUE_FALSE -> FieldType.BOOLEAN;
            case VALUE_NUMBER_INT -> FieldType.INTEGER;
            case VALUE_NUMBER_FLOAT -> FieldType.NUMBER;
            case VALUE_STRING -> {
                FieldType text = SchemaBuilder.typeOfText(parser.getString());
                yield text == FieldType.DATE || text == FieldType.TIMESTAMP ? text : FieldType.STRING;
            }
            case START_OBJECT -> FieldType.OBJECT;
            case START_ARRAY -> FieldType.ARRAY;
            default -> FieldType.STRING;
        };
    }

    private static JsonToken next(JsonParser parser) {
        return parser.nextToken();
    }

    private static long line(JsonParser parser) {
        return Math.max(1, parser.currentTokenLocation().getLineNr());
    }

    private static Long location(JacksonException e) {
        return e.getLocation() == null || e.getLocation().getLineNr() < 1 ? null : (long) e.getLocation().getLineNr();
    }

    private static boolean duplicate(JacksonException e) {
        return String.valueOf(e.getMessage()).startsWith("Duplicate");
    }

    private static Code constraint(StreamConstraintsException e) {
        String message = String.valueOf(e.getMessage());
        return message.contains("nesting depth") ? Code.TOO_DEEPLY_NESTED : Code.FIELD_TOO_LARGE;
    }

    /** A read failure of the underlying stream is not invalid JSON. */
    private static void rethrowReadFailure(JacksonException e) throws IOException {
        Throwable cause = e.getCause();
        if (cause instanceof IOException io) {
            throw io;
        }
        if (cause instanceof UncheckedIOException unchecked) {
            throw unchecked.getCause();
        }
    }

    /** A nested value made its record too large. */
    private static final class RecordTooLarge extends RuntimeException {
        final long line;

        RecordTooLarge(long line) {
            super(null, null, false, false);
            this.line = line;
        }
    }

    // ---- reading ----

    @Override
    public RecordReader openReader(InputStream content, FormatOptions options) throws IOException {
        Objects.requireNonNull(content, "content");
        return lines ? new LinesReader(content) : new DocumentReader(content);
    }

    private static Object value(JsonParser parser, JsonToken token) {
        return switch (token) {
            case VALUE_NULL -> null;
            case VALUE_TRUE -> Boolean.TRUE;
            case VALUE_FALSE -> Boolean.FALSE;
            case VALUE_NUMBER_INT -> parser.getNumberType() == JsonParser.NumberType.BIG_INTEGER
                    ? parser.getBigIntegerValue() : (Object) parser.getLongValue();
            case VALUE_NUMBER_FLOAT -> parser.getNumberTypeFP() == JsonParser.NumberTypeFP.BIG_DECIMAL
                    ? parser.getDecimalValue() : (Object) parser.getDoubleValue();
            case VALUE_STRING -> parser.getString();
            case START_OBJECT -> {
                Map<String, Object> map = new LinkedHashMap<>();
                while (parser.nextToken() == JsonToken.PROPERTY_NAME) {
                    String name = parser.currentName();
                    map.put(name, value(parser, parser.nextToken()));
                }
                yield map;
            }
            case START_ARRAY -> {
                List<Object> list = new ArrayList<>();
                JsonToken t;
                while ((t = parser.nextToken()) != JsonToken.END_ARRAY) {
                    if (t == null) {
                        throw malformed();
                    }
                    list.add(value(parser, t));
                }
                yield list;
            }
            default -> throw malformed();
        };
    }

    @SuppressWarnings("unchecked")
    private static DataRecord recordFrom(JsonParser parser, long line) {
        Object value = value(parser, JsonToken.START_OBJECT);
        return new DataRecord(line, (Map<String, Object>) value);
    }

    private static FormatException malformed() {
        return new FormatException(Code.MALFORMED_JSON.at(null));
    }

    private final class DocumentReader implements RecordReader {
        private final JsonParser parser;
        private boolean started;
        private boolean done;

        DocumentReader(InputStream content) {
            this.parser = factory.createParser(ObjectReadContext.empty(), content);
        }

        @Override
        public Optional<DataRecord> next() throws IOException {
            try {
                if (done) {
                    return Optional.empty();
                }
                if (!started) {
                    started = true;
                    JsonToken first = parser.nextToken();
                    if (first == JsonToken.START_OBJECT) {
                        done = true;
                        return Optional.of(recordFrom(parser, line(parser)));
                    }
                    if (first != JsonToken.START_ARRAY) {
                        throw new FormatException(Code.NOT_AN_ARRAY.at(null));
                    }
                }
                JsonToken token = parser.nextToken();
                if (token == JsonToken.END_ARRAY) {
                    done = true;
                    return Optional.empty();
                }
                if (token != JsonToken.START_OBJECT) {
                    throw new FormatException(Code.NOT_AN_OBJECT.at(line(parser)));
                }
                return Optional.of(recordFrom(parser, line(parser)));
            } catch (JacksonException e) {
                rethrowReadFailure(e);
                throw malformed();
            }
        }

        @Override
        public void close() {
            parser.close();
        }
    }

    private final class LinesReader implements RecordReader {
        private final InputStream content;
        private final BoundedLines lines;

        LinesReader(InputStream content) {
            this.content = content;
            this.lines = new BoundedLines(content, limits.maxRecordBytes());
        }

        @Override
        public Optional<DataRecord> next() throws IOException {
            BoundedLines.Line line;
            while ((line = lines.next()) != null) {
                if (line.tooLong()) {
                    throw new FormatException(Code.RECORD_TOO_LARGE.at(line.number()));
                }
                if (line.blank()) {
                    continue;
                }
                try (JsonParser parser = factory.createParser(ObjectReadContext.empty(), line.bytes(), 0, line.length())) {
                    if (parser.nextToken() != JsonToken.START_OBJECT) {
                        throw new FormatException(Code.NOT_AN_OBJECT.at(line.number()));
                    }
                    return Optional.of(recordFrom(parser, line.number()));
                } catch (JacksonException e) {
                    throw new FormatException(Code.MALFORMED_JSON.at(line.number()));
                }
            }
            return Optional.empty();
        }

        @Override
        public void close() throws IOException {
            content.close();
        }
    }
}
