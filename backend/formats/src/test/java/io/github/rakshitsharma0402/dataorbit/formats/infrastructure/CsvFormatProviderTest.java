package io.github.rakshitsharma0402.dataorbit.formats.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.rakshitsharma0402.dataorbit.formats.api.DataRecord;
import io.github.rakshitsharma0402.dataorbit.formats.api.FieldType;
import io.github.rakshitsharma0402.dataorbit.formats.api.FormatReport;
import io.github.rakshitsharma0402.dataorbit.formats.api.RecordReader;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaField;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.CsvValidationPolicy;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class CsvFormatProviderTest {

    private final CsvFormatProvider csv = new CsvFormatProvider(CsvValidationPolicy.DEFAULTS);

    @Test
    void optionsAreNormalizedAndChecked() {
        assertThat(csv.options(Map.of()).values()).containsExactlyInAnyOrderEntriesOf(
                Map.of("delimiter", ",", "comments", "none"));
        assertThat(csv.options(Map.of("delimiter", "tab", "comments", "hash")).values())
                .containsEntry("delimiter", "tab").containsEntry("comments", "hash");
        assertThatThrownBy(() -> csv.options(Map.of("delimiter", ":"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> csv.options(Map.of("comments", "slash"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> csv.options(Map.of("quote", "'"))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aValidFileGetsItsSchemaInHeaderOrder() throws IOException {
        FormatReport report = validate("id;name;amount;active;born;seen\n"
                + "1;Ada;12.5;true;1815-12-10;2026-12-12T10:00:00Z\n"
                + "2;;3;false;1906-12-09;2026-12-12 11:30\n", Map.of("delimiter", ";"));

        assertThat(report.valid()).isTrue();
        assertThat(report.records()).isEqualTo(2);
        assertThat(report.schema().orElseThrow().fields()).containsExactly(
                new SchemaField("id", FieldType.INTEGER, false),
                new SchemaField("name", FieldType.STRING, true),
                new SchemaField("amount", FieldType.NUMBER, false),
                new SchemaField("active", FieldType.BOOLEAN, false),
                new SchemaField("born", FieldType.DATE, false),
                new SchemaField("seen", FieldType.TIMESTAMP, false));
    }

    @Test
    void aMismatchedDialectIsInvalidWithoutSchema() throws IOException {
        FormatReport report = validate("id|name\n1|Ada\n2|Grace,Hopper\n", Map.of());

        assertThat(report.valid()).isFalse();
        assertThat(report.schema()).isEmpty();
        assertThat(report.issues()).extracting(issue -> issue.code() + "@" + issue.lineNumber())
                .containsExactly("INCONSISTENT_COLUMNS@3");
    }

    @Test
    void issuesAreBoundedByTheBudget() throws IOException {
        CsvFormatProvider small = new CsvFormatProvider(new CsvValidationPolicy(1_000, 4096, 10, 3));
        StringBuilder text = new StringBuilder("a,b\n");
        for (int i = 0; i < 50; i++) {
            text.append("1\n");
        }
        FormatReport report = small.validate(stream(text.toString()), small.options(Map.of()));

        assertThat(report.issues()).hasSize(3);
        assertThat(report.issuesTruncated()).isTrue();
    }

    @Test
    void suggestsTheDialectFromTheHead() {
        assertThat(csv.suggest(bytes("id;name\n1;Ada\n2;\"x;y\"\n")).values()).containsEntry("delimiter", ";")
                .containsEntry("comments", "none");
        assertThat(csv.suggest(bytes("# export\n\nid|name\n1|Ada\n")).values()).containsEntry("delimiter", "|")
                .containsEntry("comments", "hash");
        assertThat(csv.suggest(bytes("﻿id\tname\n1\tAda\n")).values()).containsEntry("delimiter", "tab");
        assertThat(csv.suggest(bytes("id,name\n1,Ada\n")).values()).containsEntry("delimiter", ",");
        assertThat(csv.suggest(bytes("single\nvalue\n")).values()).containsEntry("delimiter", ",");
    }

    @Test
    void theReaderSkipsTheByteOrderMarkCommentsAndBlankLinesAndKeepsLineNumbers() throws IOException {
        String text = "﻿# exported\n\nid,name\r\n  \n1,\"Ada\nLovelace\"\n# not a comment,x\n";
        List<DataRecord> records = read(text, Map.of("comments", "hash"));

        assertThat(records).containsExactly(
                new DataRecord(5, Map.of("id", "1", "name", "Ada\nLovelace")),
                new DataRecord(7, Map.of("id", "# not a comment", "name", "x")));
    }

    @Test
    void theReaderReadsATabFile() throws IOException {
        assertThat(read("a\tb\n1\t2\n", Map.of("delimiter", "tab")))
                .containsExactly(new DataRecord(2, Map.of("a", "1", "b", "2")));
    }

    @Test
    void theStreamIsClosed() throws IOException {
        Generated input = Generated.of("a,b\n", "1,2\n", 1_000, "");
        csv.validate(input, csv.options(Map.of()));
        assertThat(input.closed()).isTrue();
    }

    private FormatReport validate(String text, Map<String, String> options) throws IOException {
        return csv.validate(stream(text), csv.options(options));
    }

    private List<DataRecord> read(String text, Map<String, String> options) throws IOException {
        List<DataRecord> records = new ArrayList<>();
        try (RecordReader reader = csv.openReader(stream(text), csv.options(options))) {
            Optional<DataRecord> record;
            while ((record = reader.next()).isPresent()) {
                records.add(record.get());
            }
        }
        return records;
    }

    private static DataRecord record(long line, List<String> names, List<String> values) {
        java.util.LinkedHashMap<String, Object> map = new java.util.LinkedHashMap<>();
        for (int i = 0; i < names.size(); i++) {
            map.put(names.get(i), values.get(i));
        }
        return new DataRecord(line, map);
    }

    private static ByteArrayInputStream stream(String text) {
        return new ByteArrayInputStream(bytes(text));
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }


    @Test
    void validationHandsOnTheSameRecordsAsTheReaderInOnePass() throws IOException {
        String text = "\uFEFF# exported\n# by a tool\n\nid;name;note\n1;Ada;\"two\nlines\"\n\n2;Grace;\n3;\"Lin; Yu\";x\n";
        Map<String, String> declared = Map.of("delimiter", ";", "comments", "hash");
        List<DataRecord> fused = new ArrayList<>();
        FormatReport report = csv.validate(stream(text), csv.options(declared), (line, names, values) -> fused.add(record(line, names, values)));

        List<DataRecord> read = new ArrayList<>();
        try (RecordReader reader = csv.openReader(stream(text), csv.options(declared))) {
            Optional<DataRecord> next;
            while ((next = reader.next()).isPresent()) {
                read.add(next.get());
            }
        }
        assertThat(csv.readsRecordsWhileValidating()).isTrue();
        assertThat(report.valid()).isTrue();
        assertThat(report.records()).isEqualTo(3);
        assertThat(fused).isEqualTo(read).hasSize(3);
        assertThat(fused.get(0).values()).containsExactly(Map.entry("id", "1"), Map.entry("name", "Ada"),
                Map.entry("note", "two\nlines"));

        List<DataRecord> asText = new ArrayList<>();
        try (RecordReader reader = csv.openReader(stream(text), csv.options(declared))) {
            assertThat(reader.readsText()).isTrue();
            while (reader.next((line, names, values) -> asText.add(record(line, names, values)))) {
                // collected by the sink
            }
        }
        assertThat(asText).isEqualTo(read);
    }

    @Test
    void anInvalidFileIsReportedWhateverTheConsumerSaw() throws IOException {
        List<DataRecord> fused = new ArrayList<>();
        FormatReport report = csv.validate(stream("a,b\n1,2\n3\n"), csv.options(Map.of()),
                (line, names, values) -> fused.add(record(line, names, values)));
        assertThat(report.valid()).isFalse();
        assertThat(fused).extracting(DataRecord::line).containsExactly(2L);
    }
}
