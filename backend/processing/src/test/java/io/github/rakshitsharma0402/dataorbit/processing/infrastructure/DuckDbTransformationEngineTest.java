package io.github.rakshitsharma0402.dataorbit.processing.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.rakshitsharma0402.dataorbit.formats.api.DataRecord;
import io.github.rakshitsharma0402.dataorbit.formats.api.FieldType;
import io.github.rakshitsharma0402.dataorbit.formats.api.RecordReader;
import io.github.rakshitsharma0402.dataorbit.processing.api.ExportedTable;
import io.github.rakshitsharma0402.dataorbit.processing.api.NativeOperation;
import io.github.rakshitsharma0402.dataorbit.processing.api.NativeOperation.CastType;
import io.github.rakshitsharma0402.dataorbit.processing.api.NativeOperation.Comparison;
import io.github.rakshitsharma0402.dataorbit.processing.api.NativeOperation.Condition;
import io.github.rakshitsharma0402.dataorbit.processing.api.NativeOperation.SortKey;
import io.github.rakshitsharma0402.dataorbit.processing.api.TableColumn;
import io.github.rakshitsharma0402.dataorbit.processing.api.TransformationException;
import io.github.rakshitsharma0402.dataorbit.processing.api.TransformationException.Code;
import io.github.rakshitsharma0402.dataorbit.processing.api.TransformationSession;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DuckDbTransformationEngineTest {

    private static final List<TableColumn> CUSTOMERS = List.of(
            new TableColumn("id", FieldType.INTEGER),
            new TableColumn("name", FieldType.STRING),
            new TableColumn("status", FieldType.STRING),
            new TableColumn("amount", FieldType.NUMBER),
            new TableColumn("signup", FieldType.DATE));

    @TempDir
    Path work;

    private DuckDbTransformationEngine engine;

    @BeforeEach
    void setUp() {
        engine = new DuckDbTransformationEngine(new DuckDbSettings(work, "128MB", 2, 10_000_000));
    }

    @Test
    void loadsRecordsWithSchemaTypesAndKeepsTextWhenAValueDoesNotConvert() throws Exception {
        try (TransformationSession session = engine.open()) {
            session.loadRecords("customers", CUSTOMERS, customers());
            assertThat(session.columns("customers")).containsExactlyElementsOf(CUSTOMERS);
            assertThat(session.rowCount("customers")).isEqualTo(5);

            List<TableColumn> mixed = List.of(new TableColumn("code", FieldType.INTEGER),
                    new TableColumn("tags", FieldType.ARRAY));
            session.loadRecords("mixed", mixed, reader(
                    row("code", "1", "tags", List.of("a", "b")),
                    row("code", "x2", "tags", null)));
            assertThat(session.columns("mixed")).containsExactly(new TableColumn("code", FieldType.STRING),
                    new TableColumn("tags", FieldType.OBJECT));
            assertThat(values(session, "mixed", "code")).containsExactly("1", "x2");
        }
    }

    @Test
    void selectRenameAndCastKeepRowOrder() throws Exception {
        try (TransformationSession session = engine.open()) {
            session.loadRecords("customers", CUSTOMERS, customers());
            assertThat(session.apply("picked", List.of("customers"), new NativeOperation.Select(List.of("name", "id"))))
                    .extracting(TableColumn::name).containsExactly("name", "id");
            assertThat(values(session, "picked", "name")).containsExactly("Ada", "Bob", "Cy", "Bob", "Dee");

            assertThat(session.apply("renamed", List.of("customers"),
                    new NativeOperation.Rename(Map.of("name", "full_name"))))
                    .extracting(TableColumn::name).containsExactly("id", "full_name", "status", "amount", "signup");
            assertThatThrownBy(() -> session.apply("clash", List.of("customers"),
                    new NativeOperation.Rename(Map.of("name", "STATUS"))))
                    .isInstanceOf(TransformationException.class)
                    .extracting(e -> ((TransformationException) e).code()).isEqualTo(Code.COLUMN_DUPLICATE);

            List<TableColumn> cast = session.apply("typed", List.of("customers"),
                    new NativeOperation.Cast(Map.of("id", CastType.STRING, "amount", CastType.DECIMAL)));
            assertThat(cast).contains(new TableColumn("id", FieldType.STRING), new TableColumn("amount", FieldType.NUMBER));
            assertThat(values(session, "typed", "id")).containsExactly("1", "2", "3", "2", "4");
        }
    }

    @Test
    void castFailsOnAValueThatDoesNotConvertWithoutShowingIt() throws Exception {
        try (TransformationSession session = engine.open()) {
            session.loadRecords("customers", CUSTOMERS, customers());
            assertThatThrownBy(() -> session.apply("bad", List.of("customers"),
                    new NativeOperation.Cast(Map.of("name", CastType.INTEGER))))
                    .isInstanceOf(TransformationException.class)
                    .hasMessageNotContaining("Ada")
                    .extracting(e -> ((TransformationException) e).code()).isEqualTo(Code.TYPE_MISMATCH);
        }
    }

    @Test
    void filterBindsValuesAndHandlesNullsAndLists() throws Exception {
        try (TransformationSession session = engine.open()) {
            session.loadRecords("customers", CUSTOMERS, customers());
            session.apply("active", List.of("customers"), new NativeOperation.Filter(List.of(
                    new Condition("status", Comparison.IN, List.of("active", "trial")),
                    new Condition("amount", Comparison.GE, 10),
                    new Condition("signup", Comparison.LT, "2025-01-01"))));
            assertThat(values(session, "active", "name")).containsExactly("Ada", "Bob");

            session.apply("named", List.of("customers"), new NativeOperation.Filter(List.of(
                    new Condition("amount", Comparison.IS_NULL, null))));
            assertThat(values(session, "named", "name")).containsExactly("Dee");

            session.apply("other", List.of("customers"), new NativeOperation.Filter(List.of(
                    new Condition("status", Comparison.NOT_IN, List.of("active")))));
            assertThat(values(session, "other", "name")).containsExactly("Bob", "Cy", "Bob", "Dee");

            // A value is a value: quotes and SQL in it are compared, never run.
            session.apply("none", List.of("customers"), new NativeOperation.Filter(List.of(
                    new Condition("name", Comparison.EQ, "x' OR '1'='1"))));
            assertThat(session.rowCount("none")).isZero();

            assertThatThrownBy(() -> session.apply("wrong", List.of("customers"), new NativeOperation.Filter(List.of(
                    new Condition("missing", Comparison.EQ, "a")))))
                    .isInstanceOf(TransformationException.class)
                    .extracting(e -> ((TransformationException) e).code()).isEqualTo(Code.COLUMN_UNKNOWN);
        }
    }

    @Test
    void deduplicateKeepsTheFirstRowAndSortIsStable() throws Exception {
        try (TransformationSession session = engine.open()) {
            session.loadRecords("customers", CUSTOMERS, customers());
            session.apply("unique", List.of("customers"), new NativeOperation.Deduplicate(List.of("name")));
            assertThat(values(session, "unique", "id")).containsExactly(1L, 2L, 3L, 4L);
            session.apply("distinct", List.of("customers"), new NativeOperation.Deduplicate(List.of()));
            assertThat(session.rowCount("distinct")).isEqualTo(5);

            session.apply("sorted", List.of("customers"), new NativeOperation.Sort(List.of(
                    new SortKey("status", false), new SortKey("amount", true))));
            assertThat(values(session, "sorted", "id")).containsExactly(1L, 3L, 2L, 2L, 4L);
            assertThat(values(session, "sorted", "amount")).containsExactly(12.5, 99.0, 10.0, 3.0, null);
        }
    }

    @Test
    void unionByNameAndByPosition() throws Exception {
        try (TransformationSession session = engine.open()) {
            session.loadRecords("eu", List.of(new TableColumn("id", FieldType.INTEGER),
                    new TableColumn("region", FieldType.STRING)), reader(row("id", 1L, "region", "eu"),
                    row("id", 2L, "region", "eu")));
            session.loadRecords("us", List.of(new TableColumn("region", FieldType.STRING),
                    new TableColumn("id", FieldType.INTEGER), new TableColumn("extra", FieldType.STRING)),
                    reader(row("region", "us", "id", 3L, "extra", "x")));
            session.apply("all", List.of("eu", "us"), new NativeOperation.Union(true));
            assertThat(values(session, "all", "id")).containsExactly(1L, 2L, 3L);
            assertThat(values(session, "all", "extra")).containsExactly(null, null, "x");
            assertThatThrownBy(() -> session.apply("positional", List.of("eu", "us"), new NativeOperation.Union(false)))
                    .isInstanceOf(TransformationException.class)
                    .extracting(e -> ((TransformationException) e).code()).isEqualTo(Code.COLUMN_COUNT_MISMATCH);
        }
    }

    @Test
    void planningOnEmptyTablesReportsUnknownColumns() throws Exception {
        try (TransformationSession session = engine.open()) {
            session.createEmpty("customers", CUSTOMERS);
            session.apply("renamed", List.of("customers"), new NativeOperation.Rename(Map.of("name", "full_name")));
            assertThatThrownBy(() -> session.apply("picked", List.of("renamed"),
                    new NativeOperation.Select(List.of("name"))))
                    .isInstanceOf(TransformationException.class)
                    .hasMessage("The column 'name' does not exist.");
        }
    }

    @Test
    void exportsEveryOutputFormatAndReadsParquetBack() throws Exception {
        try (TransformationSession session = engine.open()) {
            session.loadRecords("customers", CUSTOMERS, customers());
            session.alias("saved", "customers");
            ExportedTable csv = session.export("saved", "csv");
            assertThat(text(csv)).startsWith("id,name,status,amount,signup\n1,Ada,active,12.5,2024-03-01\n");
            assertThat(text(session.export("saved", "jsonl")).lines()).hasSize(5).first().asString()
                    .contains("\"name\":\"Ada\"");
            assertThat(text(session.export("saved", "json")).strip()).startsWith("[").endsWith("]");
            ExportedTable parquet = session.export("saved", "parquet");
            try (TransformationSession other = engine.open(); InputStream in = parquet.open()) {
                other.loadParquet("back", in);
                assertThat(other.columns("back")).containsExactlyElementsOf(CUSTOMERS);
                assertThat(values(other, "back", "name")).containsExactly("Ada", "Bob", "Cy", "Bob", "Dee");
            }
        }
        try (Stream<Path> left = Files.list(work)) {
            assertThat(left).isEmpty();
        }
    }

    @Test
    void namesAreCheckedBeforeAnyStatementIsBuilt() throws Exception {
        try (TransformationSession session = engine.open()) {
            assertThatThrownBy(() -> session.createEmpty("x\"; DROP", CUSTOMERS))
                    .isInstanceOf(IllegalArgumentException.class);
            session.createEmpty("customers", CUSTOMERS);
            assertThatThrownBy(() -> session.createEmpty("customers", CUSTOMERS))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> session.apply("x", List.of("unknown"), new NativeOperation.Select(List.of("id"))))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void sqlRunsOneSelectOverItsInputsWithEveryParameterBound() throws Exception {
        try (TransformationSession session = engine.open()) {
            session.loadRecords("customers", CUSTOMERS, customers());
            Map<String, Object> parameters = new LinkedHashMap<>();
            parameters.put("min", 5L);
            parameters.put("since", java.time.LocalDate.of(2024, 4, 1));
            parameters.put("label", "x'); DROP TABLE customers; --");
            parameters.put("unused", null);
            List<TableColumn> columns = session.sql("summary", List.of("customers"), """
                    WITH recent AS (SELECT * FROM customers WHERE signup >= $since OR amount >= $min)
                    SELECT name, sum(amount) AS total, $label AS label
                    FROM recent WHERE amount >= $min GROUP BY name ORDER BY total DESC, name""", parameters);
            assertThat(columns).extracting(TableColumn::name).containsExactly("name", "total", "label");
            assertThat(values(session, "summary", "name")).containsExactly("Cy", "Ada", "Bob");
            assertThat(values(session, "summary", "label")).containsOnly("x'); DROP TABLE customers; --");
            assertThat(session.rowCount("customers")).isEqualTo(5);
            session.alias("again", "summary");
            assertThat(session.sql("counted", List.of("again"), "SELECT count(*) AS n FROM again", Map.of()))
                    .containsExactly(new TableColumn("n", FieldType.INTEGER));
        }
    }

    @Test
    void sqlThatReadsAnythingButItsInputsIsRefusedAtRunTime() throws Exception {
        Path outside = Files.writeString(work.getParent().resolve("outside-" + System.nanoTime() + ".csv"), "a\n1\n");
        try (TransformationSession session = engine.open()) {
            session.loadRecords("customers", CUSTOMERS, customers());
            session.createEmpty("other", List.of(new TableColumn("id", FieldType.INTEGER)));
            Map<String, String> refused = new LinkedHashMap<>();
            refused.put("file", "SELECT * FROM read_csv('" + outside + "')");
            refused.put("url", "SELECT * FROM read_parquet('https://example.com/x.parquet')");
            refused.put("other", "SELECT * FROM other");
            refused.put("catalog", "SELECT * FROM information_schema.tables");
            refused.put("settings", "SELECT current_setting('temp_directory') AS t FROM customers");
            refused.put("two", "SELECT 1 AS a; SELECT 2 AS b");
            refused.put("ddl", "DROP TABLE customers");
            refused.put("copy", "COPY customers TO '" + work.resolve("out.csv") + "'");
            refused.put("placeholder", "SELECT * FROM customers WHERE id = $nope");
            int i = 0;
            for (Map.Entry<String, String> e : refused.entrySet()) {
                String target = "t" + i++;
                assertThatThrownBy(() -> session.sql(target, List.of("customers"), e.getValue(), Map.of()))
                        .as(e.getKey()).isInstanceOf(TransformationException.class)
                        .satisfies(t -> assertThat(((TransformationException) t).code()).as(e.getKey())
                                .isEqualTo(Code.SQL_REFUSED))
                        .satisfies(t -> assertThat(t.getMessage()).doesNotContain(outside.toString()));
            }
            assertThat(session.rowCount("customers")).isEqualTo(5);
        } finally {
            Files.deleteIfExists(outside);
        }
        assertThat(Files.exists(work.resolve("out.csv"))).isFalse();
    }

    @Test
    void sqlErrorsAreClassifiedWithoutDuckDbText() throws Exception {
        try (TransformationSession session = engine.open()) {
            session.createEmpty("customers", CUSTOMERS);
            assertThatThrownBy(() -> session.sql("a", List.of("customers"), "SELECT secret_column FROM customers",
                    Map.of()))
                    .isInstanceOf(TransformationException.class)
                    .satisfies(t -> assertThat(((TransformationException) t).code()).isEqualTo(Code.COLUMN_UNKNOWN))
                    .satisfies(t -> assertThat(t.getMessage()).doesNotContain("secret_column"));
            assertThatThrownBy(() -> session.sql("b", List.of("customers"), "SELECT FROM WHERE", Map.of()))
                    .isInstanceOf(TransformationException.class)
                    .satisfies(t -> assertThat(((TransformationException) t).code()).isIn(Code.SQL_ERROR, Code.SQL_REFUSED));
        }
    }

    @Test
    void sessionsRunWithTheConfiguredMemoryLimitAndASpillDirectoryInTheirScratchSpace() throws Exception {
        String expected;
        try (java.sql.Connection plain = java.sql.DriverManager.getConnection("jdbc:duckdb:");
                java.sql.Statement statement = plain.createStatement()) {
            statement.execute("SET memory_limit = '128MB'");
            try (java.sql.ResultSet rows = statement.executeQuery("SELECT current_setting('memory_limit')")) {
                rows.next();
                expected = rows.getString(1);
            }
        }
        try (SandboxedDuckDb duck = SandboxedDuckDb.open(new DuckDbSettings(work, "128MB", 2, 1_000));
                java.sql.Statement statement = duck.connection().createStatement();
                java.sql.ResultSet rows = statement.executeQuery(
                        "SELECT current_setting('memory_limit'), current_setting('temp_directory')")) {
            rows.next();
            assertThat(rows.getString(1)).isEqualTo(expected);
            assertThat(rows.getString(2)).startsWith(work.toString()).endsWith("/spill");
        }
    }

    // ---- helpers ----

    private static RecordReader customers() {
        return reader(
                row("id", "1", "name", "Ada", "status", "active", "amount", "12.5", "signup", "2024-03-01"),
                row("id", "2", "name", "Bob", "status", "trial", "amount", "10", "signup", "2024-05-01"),
                row("id", "3", "name", "Cy", "status", "closed", "amount", "99", "signup", "2025-02-01"),
                row("id", "2", "name", "Bob", "status", "trial", "amount", "3", "signup", "2025-06-01"),
                row("id", "4", "name", "Dee", "status", "trial", "amount", "", "signup", ""));
    }

    private static Map<String, Object> row(Object... pairs) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            values.put((String) pairs[i], pairs[i + 1]);
        }
        return values;
    }

    @SafeVarargs
    private static RecordReader reader(Map<String, Object>... rows) {
        Iterator<Map<String, Object>> it = List.of(rows).iterator();
        return new RecordReader() {
            private long line;

            @Override
            public Optional<DataRecord> next() {
                return it.hasNext() ? Optional.of(new DataRecord(++line, it.next())) : Optional.empty();
            }

            @Override
            public void close() {
            }
        };
    }

    private static List<Object> values(TransformationSession session, String table, String column) throws Exception {
        List<Object> values = new ArrayList<>();
        try (RecordReader reader = session.read(table)) {
            Optional<DataRecord> next;
            while ((next = reader.next()).isPresent()) {
                values.add(next.get().values().get(column));
            }
        }
        return values;
    }

    private static String text(ExportedTable table) throws IOException {
        try (InputStream in = table.open()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
