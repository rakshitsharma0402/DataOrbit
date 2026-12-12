package io.github.rakshitsharma0402.dataorbit.processing.infrastructure;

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
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ParquetFormatProviderTest {

    @TempDir
    Path temp;

    private Path work;
    private ParquetFormatProvider parquet;

    @BeforeEach
    void setUp() throws IOException {
        work = Files.createDirectory(temp.resolve("work"));
        parquet = new ParquetFormatProvider(new DuckDbSettings(work, "128MB", 2, 10_000_000));
    }

    @Test
    void aValidFileGetsItsSchemaRowsAndNullability() throws Exception {
        Path file = ParquetFiles.write(temp.resolve("a.parquet"), """
                SELECT * FROM (VALUES
                  (1, 'Ada', 9.5::DOUBLE, DATE '1815-12-10', TIMESTAMP '2026-12-12 10:00:00', true, [1, 2],
                   {'city': 'London'}, 12.30::DECIMAL(10,2), 'x'::BLOB),
                  (2, NULL, 7.0::DOUBLE, DATE '1906-12-09', TIMESTAMP '2026-12-12 11:00:00', false, [3],
                   {'city': 'Arlington'}, 1.00::DECIMAL(10,2), 'y'::BLOB))
                  AS t(id, name, score, born, seen, active, numbers, address, amount, raw)
                """);

        FormatReport report = parquet.validate(Files.newInputStream(file), FormatOptions.NONE);

        assertThat(report.valid()).isTrue();
        assertThat(report.records()).isEqualTo(2);
        assertThat(report.issues()).isEmpty();
        assertThat(report.schema().orElseThrow().fields()).containsExactly(
                new SchemaField("id", FieldType.INTEGER, false),
                new SchemaField("name", FieldType.STRING, true),
                new SchemaField("score", FieldType.NUMBER, false),
                new SchemaField("born", FieldType.DATE, false),
                new SchemaField("seen", FieldType.TIMESTAMP, false),
                new SchemaField("active", FieldType.BOOLEAN, false),
                new SchemaField("numbers", FieldType.ARRAY, false),
                new SchemaField("address", FieldType.OBJECT, false),
                new SchemaField("amount", FieldType.NUMBER, false),
                new SchemaField("raw", FieldType.BINARY, false));
        assertThat(scratchLeft()).isEmpty();
    }

    @Test
    void aFileWithoutRowsIsValidWithAWarning() throws Exception {
        Path file = ParquetFiles.write(temp.resolve("empty.parquet"), "SELECT 1 AS id WHERE false");
        FormatReport report = parquet.validate(Files.newInputStream(file), FormatOptions.NONE);
        assertThat(report.valid()).isTrue();
        assertThat(report.issues()).extracting(issue -> issue.code()).containsExactly("NO_DATA_RECORDS");
    }

    @Test
    void emptyNotParquetAndDamagedFilesAreInvalid() throws Exception {
        assertThat(codes(parquet.validate(new ByteArrayInputStream(new byte[0]), FormatOptions.NONE)))
                .containsExactly("EMPTY_FILE");
        assertThat(codes(parquet.validate(stream("id,name\n1,Ada\n"), FormatOptions.NONE)))
                .containsExactly("MALFORMED_PARQUET");

        byte[] good = Files.readAllBytes(ParquetFiles.write(temp.resolve("b.parquet"),
                "SELECT i, md5(i::VARCHAR) AS s FROM range(1000) t(i)"));
        byte[] truncated = java.util.Arrays.copyOf(good, good.length / 2);
        assertThat(codes(parquet.validate(new ByteArrayInputStream(truncated), FormatOptions.NONE)))
                .containsExactly("MALFORMED_PARQUET");

        byte[] damaged = good.clone();
        for (int i = 8; i < damaged.length / 2; i++) {
            damaged[i] = (byte) 0x5A;
        }
        assertThat(codes(parquet.validate(new ByteArrayInputStream(damaged), FormatOptions.NONE)))
                .containsExactly("MALFORMED_PARQUET");
        assertThat(scratchLeft()).isEmpty();
    }

    @Test
    void anInputOverTheLimitIsAnOperationalFailure() throws Exception {
        ParquetFormatProvider small = new ParquetFormatProvider(new DuckDbSettings(work, "128MB", 1, 100));
        Path file = ParquetFiles.write(temp.resolve("c.parquet"), "SELECT i FROM range(1000) t(i)");
        assertThatThrownBy(() -> small.validate(Files.newInputStream(file), FormatOptions.NONE))
                .isInstanceOf(IOException.class);
        assertThat(scratchLeft()).isEmpty();
    }

    @Test
    void theReaderStreamsRows() throws Exception {
        Path file = ParquetFiles.write(temp.resolve("d.parquet"), "SELECT i AS id, 'n' || i AS name FROM range(3) t(i)");
        List<DataRecord> records = new ArrayList<>();
        try (RecordReader reader = parquet.openReader(Files.newInputStream(file), FormatOptions.NONE)) {
            Optional<DataRecord> record;
            while ((record = reader.next()).isPresent()) {
                records.add(record.get());
            }
        }
        assertThat(records).containsExactly(
                new DataRecord(1, Map.of("id", 0L, "name", "n0")),
                new DataRecord(2, Map.of("id", 1L, "name", "n1")),
                new DataRecord(3, Map.of("id", 2L, "name", "n2")));
        assertThat(scratchLeft()).isEmpty();
    }

    @Test
    void theSandboxRefusesOtherFilesTheNetworkExtensionsAndConfigurationChanges() throws Exception {
        Path outside = ParquetFiles.write(temp.resolve("outside.parquet"), "SELECT 1 AS id");
        try (SandboxedDuckDb duck = SandboxedDuckDb.open(new DuckDbSettings(work, "64MB", 1, 1_000),
                stream("x"), "input.bin")) {
            assertRefused(duck, "SELECT * FROM read_parquet(" + SandboxedDuckDb.literal(outside.toString()) + ")");
            assertRefused(duck, "SELECT * FROM read_csv('https://example.com/data.csv')");
            assertRefused(duck, "INSTALL httpfs");
            assertRefused(duck, "COPY (SELECT 1) TO " + SandboxedDuckDb.literal(temp.resolve("out.csv").toString()));
            assertRefused(duck, "SET enable_external_access = true");
            assertRefused(duck, "SET memory_limit = '8GB'");
            assertRefused(duck, "ATTACH " + SandboxedDuckDb.literal(temp.resolve("other.db").toString()));
        }
        assertThat(Files.exists(temp.resolve("out.csv"))).isFalse();
        assertThat(Files.exists(temp.resolve("other.db"))).isFalse();
    }

    private static void assertRefused(SandboxedDuckDb duck, String sql) {
        assertThatThrownBy(() -> {
            try (Statement statement = duck.connection().createStatement()) {
                statement.execute(sql);
            }
        }).as(sql).isInstanceOf(SQLException.class);
    }

    private List<Path> scratchLeft() throws IOException {
        try (Stream<Path> paths = Files.list(work)) {
            return paths.toList();
        }
    }

    private static List<String> codes(FormatReport report) {
        return report.issues().stream().map(issue -> issue.code()).toList();
    }

    private static InputStream stream(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }
}
