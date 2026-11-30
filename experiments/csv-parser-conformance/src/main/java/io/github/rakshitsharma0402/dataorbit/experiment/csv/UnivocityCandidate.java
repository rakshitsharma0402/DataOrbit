package io.github.rakshitsharma0402.dataorbit.experiment.csv;

import com.univocity.parsers.csv.CsvFormat;
import com.univocity.parsers.csv.CsvParser;
import com.univocity.parsers.csv.CsvParserSettings;
import com.univocity.parsers.csv.UnescapedQuoteHandling;
import io.github.rakshitsharma0402.dataorbit.experiment.csv.StrictUtf8Reader.EncodingFailure;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * uniVocity 2.9.1 behind the common contract.
 *
 * <p>Library settings: comma, double quote, comments off, no whitespace trimming, no line-ending
 * normalization inside quotes, unescaped quotes raise an error, empty lines reported, line separator
 * detected from the input (uniVocity accepts one separator per input). {@code keepQuotes} and
 * {@code keepEscapeSequences} return each field's raw source text, because the library offers no
 * other way to know whether a field was quoted. {@code maxCharsPerColumn} bounds one raw field
 * (2 × maxFieldUtf16Units + 2) and {@code maxColumns} the field count.
 *
 * <p>Adapter, per record: unquoting and doubled-quote decoding, quote checks, field units, record
 * source bytes, and line numbers (the library reports where parsing ended, not where a record began).
 */
public final class UnivocityCandidate implements Candidate {

    @Override
    public String name() {
        return "uniVocity";
    }

    @Override
    public String version() {
        return "2.9.1";
    }

    @Override
    public Map<Rule, Enforcement> enforcement() {
        Map<Rule, Enforcement> map = new EnumMap<>(Rule.class);
        map.put(Rule.ENCODING, Enforcement.ADAPTER);
        map.put(Rule.BOM, Enforcement.ADAPTER);
        map.put(Rule.LINE_SEPARATORS, Enforcement.LIBRARY);
        map.put(Rule.LINE_NUMBERS, Enforcement.ADAPTER);
        map.put(Rule.BLANK_LINES, Enforcement.ADAPTER);
        map.put(Rule.QUOTED_FIELDS, Enforcement.ADAPTER);
        map.put(Rule.QUOTE_CLOSING, Enforcement.ADAPTER);
        map.put(Rule.QUOTE_IN_UNQUOTED_FIELD, Enforcement.ADAPTER);
        map.put(Rule.HEADER_KEYS, Enforcement.ADAPTER);
        map.put(Rule.COLUMN_COUNT, Enforcement.ADAPTER);
        map.put(Rule.FIELD_LIMIT, Enforcement.ADAPTER);
        map.put(Rule.RECORD_LIMIT, Enforcement.ADAPTER);
        map.put(Rule.COLUMN_LIMIT, Enforcement.LIBRARY);
        map.put(Rule.ISSUE_BUDGET, Enforcement.ADAPTER);
        map.put(Rule.READ_FAILURE, Enforcement.ADAPTER);
        return map;
    }

    @Override
    public Result validate(InputStream source, Limits limits, RecordObserver observer) throws IOException {
        Validation validation = new Validation(limits, observer);
        CsvParser parser = new CsvParser(settings(limits));
        long line = 1;
        try (StrictUtf8Reader reader = new StrictUtf8Reader(source)) {
            parser.beginParsing(reader);
            String[] raw;
            while ((raw = parser.parseNext()) != null) {
                long start = line;
                line += 1 + lineBreaksInside(raw);
                Code problem = null;
                long recordBytes = 0;
                List<String> fields = validation.wantsFields() ? new ArrayList<>(raw.length) : null;
                for (int i = 0; i < raw.length && problem == null; i++) {
                    String text = raw[i] == null ? "" : raw[i];
                    String decoded = decode(text);
                    if (decoded == null) {
                        problem = Code.MALFORMED_CSV;
                    } else if (decoded.length() > limits.maxFieldUtf16Units()) {
                        problem = Code.FIELD_TOO_LARGE;
                    } else {
                        char[] chars = text.toCharArray();
                        recordBytes += Validation.utf8Length(chars, 0, chars.length) + (i > 0 ? 1 : 0);
                        if (recordBytes > limits.maxRecordSourceBytes()) {
                            problem = Code.RECORD_TOO_LARGE;
                        } else if (fields != null) {
                            fields.add(decoded);
                        }
                    }
                }
                if (problem != null) {
                    validation.fatal(problem, start);
                    break;
                }
                boolean blank = raw.length == 1 && isBlank(raw[0]);
                if (!validation.record(start, raw.length, blank, fields == null ? List.of() : fields)) {
                    break;
                }
            }
        } catch (RuntimeException e) {
            EncodingFailure encoding = find(e, EncodingFailure.class);
            IOException io = find(e, IOException.class);
            String message = String.valueOf(e.getMessage());
            if (encoding != null) {
                validation.fatal(Code.INVALID_ENCODING, encoding.line());
            } else if (io != null) {
                throw io;
            } else if (message.contains("exceeds the maximum number of characters")) {
                validation.fatal(Code.FIELD_TOO_LARGE, line);
            } else if (find(e, ArrayIndexOutOfBoundsException.class) != null) {
                // uniVocity 2.9.1 reports exceeding maxColumns only as an internal
                // ArrayIndexOutOfBoundsException, with no message of its own.
                validation.fatal(Code.TOO_MANY_COLUMNS, line);
            } else {
                validation.fatal(Code.MALFORMED_CSV, line);
            }
        } finally {
            parser.stopParsing();
        }
        return validation.finish();
    }

    private static CsvParserSettings settings(Limits limits) {
        CsvParserSettings settings = new CsvParserSettings();
        CsvFormat format = settings.getFormat();
        format.setDelimiter(',');
        format.setQuote('"');
        format.setQuoteEscape('"');
        format.setComment('\0');
        settings.setCommentProcessingEnabled(false);
        settings.setLineSeparatorDetectionEnabled(true);
        settings.setIgnoreLeadingWhitespaces(false);
        settings.setIgnoreTrailingWhitespaces(false);
        settings.setIgnoreLeadingWhitespacesInQuotes(false);
        settings.setIgnoreTrailingWhitespacesInQuotes(false);
        settings.setNormalizeLineEndingsWithinQuotes(false);
        settings.setKeepQuotes(true);
        settings.setKeepEscapeSequences(true);
        settings.setUnescapedQuoteHandling(UnescapedQuoteHandling.RAISE_ERROR);
        settings.setSkipEmptyLines(false);
        settings.setHeaderExtractionEnabled(false);
        settings.setNullValue("");
        settings.setEmptyValue("");
        settings.setReadInputOnSeparateThread(false);
        settings.setMaxCharsPerColumn(2 * limits.maxFieldUtf16Units() + 2);
        settings.setMaxColumns(limits.maxColumns());
        return settings;
    }

    /** Decodes a raw field; {@code null} if its quoting is not strict CSV. */
    static String decode(String raw) {
        if (raw.startsWith("\"")) {
            if (raw.length() < 2 || !raw.endsWith("\"")) {
                return null;
            }
            StringBuilder out = new StringBuilder(raw.length() - 2);
            for (int i = 1; i < raw.length() - 1; i++) {
                char c = raw.charAt(i);
                if (c == '"') {
                    if (i + 1 < raw.length() - 1 && raw.charAt(i + 1) == '"') {
                        i++;
                    } else {
                        return null;
                    }
                }
                out.append(c);
            }
            return out.toString();
        }
        return raw.indexOf('"') >= 0 ? null : raw;
    }

    private static boolean isBlank(String raw) {
        String text = raw == null ? "" : raw;
        char[] chars = text.toCharArray();
        return Validation.isHorizontalWhitespace(chars, 0, chars.length);
    }

    private static long lineBreaksInside(String[] raw) {
        long breaks = 0;
        for (String field : raw) {
            if (field == null) {
                continue;
            }
            for (int i = 0; i < field.length(); i++) {
                char c = field.charAt(i);
                if (c == '\r' || (c == '\n' && (i == 0 || field.charAt(i - 1) != '\r'))) {
                    breaks++;
                }
            }
        }
        return breaks;
    }

    private static <T extends Throwable> T find(Throwable t, Class<T> type) {
        for (Throwable c = t; c != null; c = c.getCause()) {
            if (type.isInstance(c)) {
                return type.cast(c);
            }
        }
        return null;
    }
}
