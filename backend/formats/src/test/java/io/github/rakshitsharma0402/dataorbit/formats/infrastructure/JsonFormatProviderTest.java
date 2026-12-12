package io.github.rakshitsharma0402.dataorbit.formats.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.rakshitsharma0402.dataorbit.formats.api.DataRecord;
import io.github.rakshitsharma0402.dataorbit.formats.api.FieldType;
import io.github.rakshitsharma0402.dataorbit.formats.api.FormatOptions;
import io.github.rakshitsharma0402.dataorbit.formats.api.FormatReport;
import io.github.rakshitsharma0402.dataorbit.formats.api.RecordReader;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaField;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

class JsonFormatProviderTest {

    private static final JsonLimits SMALL = new JsonLimits(200, 50, 4, 5, 3);

    private final JsonFormatProvider json = JsonFormatProvider.json(JsonLimits.DEFAULTS);
    private final JsonFormatProvider jsonl = JsonFormatProvider.jsonLines(JsonLimits.DEFAULTS);

    @Test
    void anArrayOfObjectsGetsItsSchema() throws IOException {
        FormatReport report = json.validate(stream("""
                [
                  {"id": 1, "name": "Ada", "score": 9.5, "tags": ["a"], "address": {"city": "London"}},
                  {"id": 2, "name": null, "score": 7, "born": "1906-12-09", "active": true}
                ]
                """), FormatOptions.NONE);

        assertThat(report.valid()).isTrue();
        assertThat(report.records()).isEqualTo(2);
        assertThat(report.schema().orElseThrow().fields()).containsExactly(
                new SchemaField("id", FieldType.INTEGER, false),
                new SchemaField("name", FieldType.STRING, true),
                new SchemaField("score", FieldType.NUMBER, false),
                new SchemaField("tags", FieldType.ARRAY, true),
                new SchemaField("address", FieldType.OBJECT, true),
                new SchemaField("born", FieldType.DATE, true),
                new SchemaField("active", FieldType.BOOLEAN, true));
    }

    @Test
    void aSingleObjectIsOneRecord() throws IOException {
        FormatReport report = json.validate(stream("{\"a\": 1}"), FormatOptions.NONE);
        assertThat(report.valid()).isTrue();
        assertThat(report.records()).isEqualTo(1);
    }

    @Test
    void anEmptyArrayIsValidWithAWarning() throws IOException {
        FormatReport report = json.validate(stream("[]"), FormatOptions.NONE);
        assertThat(report.valid()).isTrue();
        assertThat(codes(report)).containsExactly("NO_DATA_RECORDS@null");
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            empty                   |                                     | EMPTY_FILE@null
            malformed               | [{"a": 1},                           | MALFORMED_JSON@1
            scalar at the top       | 42                                  | NOT_AN_ARRAY@1
            duplicate field         | [{"a": 1, "a": 2}]                  | DUPLICATE_FIELD@1
            trailing content        | [{"a": 1}] [                        | TRAILING_CONTENT@1
            """)
    void invalidDocumentsAreReported(String name, String text, String expected) throws IOException {
        FormatReport report = json.validate(stream(text == null ? "" : text), FormatOptions.NONE);
        assertThat(report.valid()).isFalse();
        assertThat(report.schema()).isEmpty();
        assertThat(codes(report)).containsExactly(expected);
    }

    @Test
    void nonObjectElementsAreReportedUpToTheBudget() throws IOException {
        JsonFormatProvider small = JsonFormatProvider.json(SMALL);
        FormatReport report = small.validate(stream("[1, 2, [3], 4, 5, 6]"), FormatOptions.NONE);
        assertThat(codes(report)).containsExactly("NOT_AN_OBJECT@1", "NOT_AN_OBJECT@1", "NOT_AN_OBJECT@1");
        assertThat(report.issuesTruncated()).isTrue();
    }

    @Test
    void limitsAreEnforced() throws IOException {
        JsonFormatProvider small = JsonFormatProvider.json(SMALL);
        assertThat(codes(small.validate(stream("[{\"a\": \"" + "x".repeat(60) + "\"}]"), FormatOptions.NONE)))
                .containsExactly("FIELD_TOO_LARGE@1");
        assertThat(codes(small.validate(stream("[{\"a\": [[[[1]]]]}]"), FormatOptions.NONE)))
                .containsExactly("TOO_DEEPLY_NESTED@1");
        assertThat(codes(small.validate(stream("[{\"a\": [" + "1,".repeat(150) + "1]}]"), FormatOptions.NONE)))
                .containsExactly("RECORD_TOO_LARGE@1");
        assertThat(codes(small.validate(stream("[{\"a\":1,\"b\":1,\"c\":1},{\"d\":1,\"e\":1,\"f\":1}]"),
                FormatOptions.NONE))).containsExactly("TOO_MANY_FIELDS@1");
    }

    @Test
    void jsonLinesValidatesEachLineAndKeepsGoing() throws IOException {
        FormatReport report = jsonl.validate(stream("{\"a\": 1}\n\n[1]\n{\"a\": \n{\"a\": 2, \"a\": 3}\n{\"a\": 4}\n"),
                FormatOptions.NONE);
        assertThat(report.valid()).isFalse();
        assertThat(codes(report)).containsExactly("NOT_AN_OBJECT@3", "MALFORMED_JSON@4", "DUPLICATE_FIELD@5");
    }

    @Test
    void jsonLinesGetsItsSchemaAndCountsRecords() throws IOException {
        FormatReport report = jsonl.validate(stream("{\"id\": 1}\r\n{\"id\": 2.5, \"x\": \"y\"}\r\n"), FormatOptions.NONE);
        assertThat(report.valid()).isTrue();
        assertThat(report.records()).isEqualTo(2);
        assertThat(report.schema().orElseThrow().fields()).containsExactly(
                new SchemaField("id", FieldType.NUMBER, false), new SchemaField("x", FieldType.STRING, true));
    }

    @Test
    void aTooLongLineIsReportedWithoutHoldingIt() throws IOException {
        JsonFormatProvider small = JsonFormatProvider.jsonLines(SMALL);
        FormatReport report = small.validate(stream("{\"a\": 1}\n{\"a\": \"" + "x".repeat(300) + "\"}\n{\"a\": 2}\n"),
                FormatOptions.NONE);
        assertThat(codes(report)).containsExactly("RECORD_TOO_LARGE@2");
    }

    @Test
    void readersReturnRecordsWithNestedValues() throws IOException {
        assertThat(read(json, "[{\"a\": 1, \"b\": {\"c\": [true, null, 2.5]}}, {\"a\": 12345678901234567890}]"))
                .containsExactly(
                        new DataRecord(1, Map.of("a", 1L, "b", Map.of("c", java.util.Arrays.asList(true, null, 2.5)))),
                        new DataRecord(1, Map.of("a", new java.math.BigInteger("12345678901234567890"))));
        assertThat(read(jsonl, "{\"a\": \"x\"}\n\n{\"a\": \"y\"}"))
                .containsExactly(new DataRecord(1, Map.of("a", "x")), new DataRecord(3, Map.of("a", "y")));
    }

    @Test
    void jsonFormatsHaveNoOptions() {
        assertThat(json.options(Map.of())).isEqualTo(FormatOptions.NONE);
        assertThatThrownBy(() -> jsonl.options(Map.of("delimiter", ","))).isInstanceOf(IllegalArgumentException.class);
    }

    private static List<DataRecord> read(JsonFormatProvider provider, String text) throws IOException {
        List<DataRecord> records = new ArrayList<>();
        try (RecordReader reader = provider.openReader(stream(text), FormatOptions.NONE)) {
            Optional<DataRecord> record;
            while ((record = reader.next()).isPresent()) {
                records.add(record.get());
            }
        }
        return records;
    }

    private static List<String> codes(FormatReport report) {
        return report.issues().stream().map(issue -> issue.code() + "@" + issue.lineNumber()).toList();
    }

    private static ByteArrayInputStream stream(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }
}
