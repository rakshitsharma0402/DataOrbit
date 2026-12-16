package io.github.rakshitsharma0402.dataorbit.processing.infrastructure;

import io.github.rakshitsharma0402.dataorbit.formats.api.DataRecord;
import io.github.rakshitsharma0402.dataorbit.formats.api.FieldSink;
import io.github.rakshitsharma0402.dataorbit.formats.api.FieldType;
import io.github.rakshitsharma0402.dataorbit.formats.api.FormatException;
import io.github.rakshitsharma0402.dataorbit.formats.api.RecordReader;
import io.github.rakshitsharma0402.dataorbit.processing.api.ExportedTable;
import io.github.rakshitsharma0402.dataorbit.processing.api.NativeOperation;
import io.github.rakshitsharma0402.dataorbit.processing.api.NativeOperation.CastType;
import io.github.rakshitsharma0402.dataorbit.processing.api.NativeOperation.Comparison;
import io.github.rakshitsharma0402.dataorbit.processing.api.NativeOperation.Condition;
import io.github.rakshitsharma0402.dataorbit.processing.api.SqlInspection;
import io.github.rakshitsharma0402.dataorbit.processing.api.TableColumn;
import io.github.rakshitsharma0402.dataorbit.processing.api.TransformationException;
import io.github.rakshitsharma0402.dataorbit.processing.api.TransformationException.Code;
import io.github.rakshitsharma0402.dataorbit.processing.api.TransformationSession;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.duckdb.DuckDBAppender;
import org.duckdb.DuckDBConnection;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * A transformation session on one sandboxed DuckDB database. Every table is created with
 * {@code CREATE TABLE ... AS SELECT ... ORDER BY rowid}, so row order is kept from step to step
 * (insertion order is preserved); every identifier is quoted and every value is bound, never pasted.
 * DuckDB's own error text is never passed on: it can contain data values and paths.
 */
final class DuckDbSession implements TransformationSession {

    private static final Pattern TABLE = Pattern.compile("[a-z][a-z0-9_]{0,62}");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final SandboxedDuckDb duck;
    /** Aliases made by {@link #alias}: name to the base table it stands for. */
    private final Map<String, String> aliases = new HashMap<>();
    private final Set<String> tables = new HashSet<>();
    private volatile Statement running;
    private int files;

    DuckDbSession(SandboxedDuckDb duck) {
        this.duck = Objects.requireNonNull(duck, "duck");
    }

    // ---- creating tables ----

    @Override
    public void createEmpty(String table, List<TableColumn> columns) throws TransformationException {
        String name = newTable(table);
        if (columns.isEmpty()) {
            throw new TransformationException(Code.INPUT_UNREADABLE, "The input has no columns.");
        }
        List<String> definitions = new ArrayList<>();
        for (TableColumn column : columns) {
            definitions.add(quote(column.name()) + " " + duckType(column.type()));
        }
        execute("CREATE TABLE " + quote(name) + " (" + String.join(", ", definitions) + ")", List.of());
        tables.add(name);
    }

    @Override
    public void loadParquet(String table, InputStream content) throws IOException, TransformationException {
        String name = newTable(table);
        Path file = duck.spool(content, "in-" + (++files) + ".parquet");
        execute("CREATE TABLE " + quote(name) + " AS SELECT * FROM read_parquet("
                + SandboxedDuckDb.literal(file.toString()) + ")", List.of());
        Files.deleteIfExists(file);
        tables.add(name);
    }

    @Override
    public void loadRecords(String table, List<TableColumn> columns, RecordReader records)
            throws IOException, TransformationException {
        String name = newTable(table);
        try (RecordReader reader = records) {
            if (columns.isEmpty()) {
                throw new TransformationException(Code.INPUT_UNREADABLE, "The input has no columns.");
            }
            String load = "__load_" + name;
            List<String> definitions = new ArrayList<>();
            for (TableColumn column : columns) {
                definitions.add(quote(column.name()) + " VARCHAR");
            }
            // A failed earlier load of the same table may have left its loading table behind.
            execute("CREATE OR REPLACE TABLE " + quote(load) + " (" + String.join(", ", definitions) + ")", List.of());
            append(load, columns, reader);
            List<String> selected = typedColumns(load, columns);
            execute("CREATE TABLE " + quote(name) + " AS SELECT " + String.join(", ", selected) + " FROM "
                    + quote(load) + " ORDER BY rowid", List.of());
            execute("DROP TABLE " + quote(load), List.of());
            tables.add(name);
        } catch (FormatException e) {
            throw new TransformationException(Code.INPUT_UNREADABLE, "The input could not be read in its format.");
        }
    }

    private void append(String load, List<TableColumn> columns, RecordReader reader)
            throws IOException, TransformationException {
        try (DuckDBAppender appender = ((DuckDBConnection) duck.connection()).createAppender(
                DuckDBConnection.DEFAULT_SCHEMA, load)) {
            if (reader.readsText()) {
                appendText(appender, columns, reader);
                return;
            }
            Optional<DataRecord> next;
            while ((next = reader.next()).isPresent()) {
                Map<String, Object> values = next.get().values();
                appender.beginRow();
                for (TableColumn column : columns) {
                    String text = text(values.get(column.name()));
                    if (text == null) {
                        appender.appendNull();
                    } else {
                        appender.append(text);
                    }
                }
                appender.endRow();
            }
        } catch (SQLException e) {
            throw failure(e, Code.INPUT_UNREADABLE, "The input could not be loaded.");
        }
    }

    /**
     * The same rows as the general path for a reader of text records (CSV), without a map per record:
     * each column's position among the record's names is looked up once per list of names.
     */
    private static void appendText(DuckDBAppender appender, List<TableColumn> columns, RecordReader reader)
            throws IOException, SQLException {
        int[] positions = new int[columns.size()];
        List<?>[] namesSeen = new List<?>[1];
        SQLException[] failure = new SQLException[1];
        FieldSink sink = (line, names, values) -> {
            if (failure[0] != null) {
                return;
            }
            if (names != namesSeen[0]) {
                namesSeen[0] = names;
                for (int c = 0; c < positions.length; c++) {
                    positions[c] = names.indexOf(columns.get(c).name());
                }
            }
            try {
                appender.beginRow();
                for (int position : positions) {
                    String text = position < 0 || position >= values.size() ? null : values.get(position);
                    if (text == null) {
                        appender.appendNull();
                    } else {
                        appender.append(text);
                    }
                }
                appender.endRow();
            } catch (SQLException e) {
                failure[0] = e;
            }
        };
        while (failure[0] == null && reader.next(sink)) {
            // Each record is appended by the sink.
        }
        if (failure[0] != null) {
            throw failure[0];
        }
    }

    /**
     * The select list that gives each loaded text column its schema type, or keeps it as text when a
     * value does not convert. One query counts the values that would not convert, for all columns.
     */
    private List<String> typedColumns(String load, List<TableColumn> columns) throws TransformationException {
        List<String> checks = new ArrayList<>();
        for (TableColumn column : columns) {
            String type = duckType(column.type());
            String q = quote(column.name());
            checks.add(type.equals("VARCHAR") ? "0"
                    : "count(*) FILTER (WHERE " + q + " IS NOT NULL AND " + q + " <> '' AND TRY_CAST(" + q
                            + " AS " + type + ") IS NULL)");
        }
        List<Long> failing = new ArrayList<>();
        try (Statement statement = statement();
                ResultSet rows = statement.executeQuery("SELECT " + String.join(", ", checks) + " FROM " + quote(load))) {
            rows.next();
            for (int i = 1; i <= columns.size(); i++) {
                failing.add(rows.getLong(i));
            }
        } catch (SQLException e) {
            throw failure(e, Code.INPUT_UNREADABLE, "The input could not be loaded.");
        } finally {
            running = null;
        }
        List<String> selected = new ArrayList<>();
        for (int i = 0; i < columns.size(); i++) {
            TableColumn column = columns.get(i);
            String type = duckType(column.type());
            String q = quote(column.name());
            selected.add(type.equals("VARCHAR") || failing.get(i) > 0 ? q
                    : "TRY_CAST(NULLIF(" + q + ", '') AS " + type + ") AS " + q);
        }
        return selected;
    }

    @Override
    public void alias(String target, String source) throws TransformationException {
        String name = newTable(target);
        String base = base(source);
        execute("CREATE VIEW " + quote(name) + " AS SELECT * FROM " + quote(base), List.of());
        aliases.put(name, base);
    }

    // ---- sql nodes ----

    @Override
    public List<TableColumn> sql(String target, List<String> inputs, String query, Map<String, ?> parameters)
            throws TransformationException {
        Objects.requireNonNull(query, "query");
        Objects.requireNonNull(parameters, "parameters");
        for (String input : inputs) {
            base(input);
        }
        String name = newTable(target);
        JsonNode parsed = JSON.readTree(single("SELECT json_serialize_sql(?::VARCHAR)", query));
        SqlInspection inspection = DuckDbSqlInspector.inspectSerialized(parsed.toString());
        if (!inspection.singleSelect()) {
            throw new TransformationException(Code.SQL_REFUSED, "The query must be exactly one SELECT statement.");
        }
        if (!inspection.tableFunctions().isEmpty() || !inspection.qualifiedTables().isEmpty()
                || !inspection.refusedFunctions().isEmpty()
                || !Set.copyOf(inputs).containsAll(inspection.tables())) {
            throw new TransformationException(Code.SQL_REFUSED, "The query may read only the inputs of its node.");
        }
        List<Object> values = new ArrayList<>();
        Map<String, Integer> positions = new LinkedHashMap<>();
        number(parsed, positions, parameters, values);
        for (JsonNode statement : parsed.path("statements")) {
            if (statement instanceof ObjectNode object) {
                ArrayNode map = object.putArray("named_param_map");
                positions.forEach((key, position) -> map.addObject().put("key", key).put("value", position));
            }
        }
        String regenerated = single("SELECT json_deserialize_sql(?::JSON)", parsed.toString());
        execute("CREATE TABLE " + quote(name) + " AS " + regenerated, values);
        tables.add(name);
        return columns(name);
    }

    /** Numbers the {@code $name} placeholders in order of first use and collects their values. */
    private static void number(JsonNode node, Map<String, Integer> positions, Map<String, ?> parameters,
            List<Object> values) throws TransformationException {
        if (node instanceof ObjectNode object && "PARAMETER".equals(object.path("class").asString(""))) {
            String identifier = object.path("identifier").asString("");
            if (!parameters.containsKey(identifier)) {
                throw new TransformationException(Code.SQL_REFUSED,
                        "The query uses a placeholder that is not a parameter of the pipeline.");
            }
            Integer position = positions.get(identifier);
            if (position == null) {
                position = positions.size() + 1;
                positions.put(identifier, position);
                values.add(parameters.get(identifier));
            }
            object.put("identifier", String.valueOf(position));
            return;
        }
        for (JsonNode child : node) {
            number(child, positions, parameters, values);
        }
    }

    /** Runs a one-value query with one bound text and returns its text result. */
    private String single(String sql, String argument) throws TransformationException {
        try (PreparedStatement statement = duck.connection().prepareStatement(sql)) {
            running = statement;
            statement.setString(1, argument);
            try (ResultSet rows = statement.executeQuery()) {
                rows.next();
                return rows.getString(1);
            }
        } catch (SQLException e) {
            throw failure(e, Code.SQL_ERROR, "The query could not be parsed.");
        } finally {
            running = null;
        }
    }

    // ---- native operations ----

    @Override
    public List<TableColumn> apply(String target, List<String> sources, NativeOperation operation)
            throws TransformationException {
        Objects.requireNonNull(operation, "operation");
        if (sources.isEmpty()) {
            throw new IllegalArgumentException("at least one source");
        }
        List<String> bases = new ArrayList<>();
        for (String source : sources) {
            bases.add(base(source));
        }
        String name = newTable(target);
        List<Object> values = new ArrayList<>();
        String select = switch (operation) {
            case NativeOperation.Union union -> union(bases, union.byName());
            default -> {
                if (bases.size() != 1) {
                    throw new IllegalArgumentException("this operation takes exactly one source");
                }
                yield single(bases.getFirst(), operation, values);
            }
        };
        execute("CREATE TABLE " + quote(name) + " AS " + select, values);
        tables.add(name);
        return columns(name);
    }

    private String single(String base, NativeOperation operation, List<Object> values) throws TransformationException {
        Map<String, String> columns = duckColumns(base);
        String from = " FROM " + quote(base);
        return switch (operation) {
            case NativeOperation.Select select -> {
                List<String> list = new ArrayList<>();
                for (String column : select.columns()) {
                    list.add(quote(known(columns, column)));
                }
                yield "SELECT " + String.join(", ", list) + from + " ORDER BY rowid";
            }
            case NativeOperation.Rename rename -> {
                for (String old : rename.names().keySet()) {
                    known(columns, old);
                }
                List<String> list = new ArrayList<>();
                Set<String> seen = new HashSet<>();
                for (String column : columns.keySet()) {
                    String renamed = rename.names().getOrDefault(column, column);
                    if (!seen.add(renamed.toLowerCase(Locale.ROOT))) {
                        throw new TransformationException(Code.COLUMN_DUPLICATE,
                                "The column name '" + safe(renamed) + "' would occur twice.");
                    }
                    list.add(quote(column) + " AS " + quote(renamed));
                }
                yield "SELECT " + String.join(", ", list) + from + " ORDER BY rowid";
            }
            case NativeOperation.Filter filter -> {
                List<String> conditions = new ArrayList<>();
                for (Condition condition : filter.conditions()) {
                    conditions.add(condition(known(columns, condition.column()), condition, values));
                }
                yield "SELECT *" + from + " WHERE " + String.join(" AND ", conditions) + " ORDER BY rowid";
            }
            case NativeOperation.Cast cast -> {
                for (String column : cast.types().keySet()) {
                    known(columns, column);
                }
                List<String> list = new ArrayList<>();
                for (Map.Entry<String, String> column : columns.entrySet()) {
                    CastType type = cast.types().get(column.getKey());
                    String q = quote(column.getKey());
                    if (type == null) {
                        list.add(q);
                    } else {
                        String value = column.getValue().equals("VARCHAR") ? "NULLIF(" + q + ", '')" : q;
                        list.add("CAST(" + value + " AS " + castType(type) + ") AS " + q);
                    }
                }
                yield "SELECT " + String.join(", ", list) + from + " ORDER BY rowid";
            }
            case NativeOperation.Deduplicate deduplicate -> {
                Collection<String> keys = deduplicate.keys().isEmpty() ? columns.keySet() : deduplicate.keys();
                List<String> list = new ArrayList<>();
                for (String key : keys) {
                    list.add(quote(known(columns, key)));
                }
                yield "SELECT *" + from + " QUALIFY row_number() OVER (PARTITION BY " + String.join(", ", list)
                        + " ORDER BY rowid) = 1 ORDER BY rowid";
            }
            case NativeOperation.Sort sort -> {
                List<String> list = new ArrayList<>();
                for (NativeOperation.SortKey key : sort.keys()) {
                    list.add(quote(known(columns, key.column())) + (key.descending() ? " DESC" : " ASC") + " NULLS LAST");
                }
                yield "SELECT *" + from + " ORDER BY " + String.join(", ", list) + ", rowid";
            }
            case NativeOperation.Union union -> throw new IllegalStateException("union is handled separately");
        };
    }

    private String union(List<String> bases, boolean byName) throws TransformationException {
        if (bases.size() < 2) {
            throw new IllegalArgumentException("a union takes two or more sources");
        }
        if (!byName) {
            int count = duckColumns(bases.getFirst()).size();
            for (String base : bases) {
                if (duckColumns(base).size() != count) {
                    throw new TransformationException(Code.COLUMN_COUNT_MISMATCH,
                            "The inputs of a union by position must have the same number of columns.");
                }
            }
        }
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < bases.size(); i++) {
            parts.add("SELECT *, " + i + " AS __src, rowid AS __ord FROM " + quote(bases.get(i)));
        }
        return "SELECT * EXCLUDE (__src, __ord) FROM (" + String.join(byName ? " UNION ALL BY NAME " : " UNION ALL ", parts)
                + ") ORDER BY __src, __ord";
    }

    private static String condition(String column, Condition condition, List<Object> values)
            throws TransformationException {
        String q = quote(column);
        Comparison op = condition.op();
        if (op == Comparison.IS_NULL) {
            return q + " IS NULL";
        }
        if (op == Comparison.NOT_NULL) {
            return q + " IS NOT NULL";
        }
        if (op == Comparison.IN || op == Comparison.NOT_IN) {
            if (!(condition.value() instanceof List<?> list) || list.isEmpty()) {
                throw new TransformationException(Code.TYPE_MISMATCH,
                        "The filter on '" + safe(column) + "' needs a list of values.");
            }
            List<String> marks = new ArrayList<>();
            for (Object value : list) {
                values.add(scalar(column, value));
                marks.add("?");
            }
            String in = q + " IN (" + String.join(", ", marks) + ")";
            // NOT IN keeps nulls out, like every other comparison.
            return op == Comparison.IN ? in : "(" + q + " IS NOT NULL AND NOT " + in + ")";
        }
        values.add(scalar(column, condition.value()));
        String symbol = switch (op) {
            case EQ -> "=";
            case NE -> "<>";
            case LT -> "<";
            case LE -> "<=";
            case GT -> ">";
            case GE -> ">=";
            default -> throw new IllegalStateException();
        };
        return q + " " + symbol + " ?";
    }

    private static Object scalar(String column, Object value) throws TransformationException {
        if (value instanceof String || value instanceof Boolean || value instanceof Long || value instanceof Integer
                || value instanceof Double || value instanceof BigDecimal) {
            return value;
        }
        if (value instanceof BigInteger big) {
            return new BigDecimal(big);
        }
        throw new TransformationException(Code.TYPE_MISMATCH,
                "The filter on '" + safe(column) + "' needs a single text, number or boolean value.");
    }

    private static String castType(CastType type) {
        return switch (type) {
            case STRING -> "VARCHAR";
            case INTEGER -> "BIGINT";
            case DECIMAL -> "DECIMAL(38, 10)";
            case DOUBLE -> "DOUBLE";
            case BOOLEAN -> "BOOLEAN";
            case DATE -> "DATE";
            case TIMESTAMP -> "TIMESTAMP";
        };
    }

    // ---- reading ----

    @Override
    public List<TableColumn> columns(String table) throws TransformationException {
        List<TableColumn> columns = new ArrayList<>();
        for (Map.Entry<String, String> column : duckColumns(base(table)).entrySet()) {
            columns.add(new TableColumn(column.getKey(), fieldType(column.getValue())));
        }
        return columns;
    }

    @Override
    public long rowCount(String table) throws TransformationException {
        try (Statement statement = statement();
                ResultSet rows = statement.executeQuery("SELECT count(*) FROM " + quote(base(table)))) {
            rows.next();
            return rows.getLong(1);
        } catch (SQLException e) {
            throw failure(e, Code.SQL_ERROR, "The rows could not be counted.");
        } finally {
            running = null;
        }
    }

    @Override
    public RecordReader read(String table) throws TransformationException {
        String base = base(table);
        try {
            Statement statement = duck.connection().createStatement();
            ResultSet rows = statement.executeQuery("SELECT * FROM " + quote(base) + " ORDER BY rowid");
            return new TableReader(statement, rows);
        } catch (SQLException e) {
            throw failure(e, Code.SQL_ERROR, "The table could not be read.");
        }
    }

    @Override
    public ExportedTable export(String table, String formatId) throws TransformationException {
        String base = base(table);
        String options = switch (formatId) {
            case "csv" -> "FORMAT csv, HEADER true";
            case "json" -> "FORMAT json, ARRAY true";
            case "jsonl" -> "FORMAT json";
            case "parquet" -> "FORMAT parquet";
            default -> throw new IllegalArgumentException("unknown output format");
        };
        Path file = duck.scratchFile("out-" + (++files) + "." + formatId);
        execute("COPY (SELECT * FROM " + quote(base) + " ORDER BY rowid) TO "
                + SandboxedDuckDb.literal(file.toString()) + " (" + options + ")", List.of());
        try {
            long size = Files.size(file);
            return new Exported(formatId, size, file);
        } catch (IOException e) {
            throw new TransformationException(Code.RESOURCE_EXHAUSTED, "The output could not be written.");
        }
    }

    private record Exported(String formatId, long sizeBytes, Path file) implements ExportedTable {
        @Override
        public InputStream open() throws IOException {
            return Files.newInputStream(file);
        }
    }

    @Override
    public void interrupt() {
        Statement statement = running;
        if (statement != null) {
            try {
                statement.cancel();
            } catch (SQLException | RuntimeException e) {
                // nothing more to do: the statement ends anyway
            }
        }
    }

    @Override
    public void close() throws IOException {
        duck.close();
    }

    // ---- helpers ----

    private String newTable(String table) {
        if (!TABLE.matcher(table).matches()) {
            throw new IllegalArgumentException("invalid table name");
        }
        if (tables.contains(table) || aliases.containsKey(table)) {
            throw new IllegalArgumentException("the table exists already");
        }
        return table;
    }

    private String base(String table) {
        String base = aliases.getOrDefault(table, table);
        if (!tables.contains(base)) {
            throw new IllegalArgumentException("unknown table " + table);
        }
        return base;
    }

    private static String known(Map<String, String> columns, String column) throws TransformationException {
        if (!columns.containsKey(column)) {
            throw new TransformationException(Code.COLUMN_UNKNOWN, "The column '" + safe(column) + "' does not exist.");
        }
        return column;
    }

    /** Column names to DuckDB type names, in order. */
    private Map<String, String> duckColumns(String base) throws TransformationException {
        Map<String, String> columns = new LinkedHashMap<>();
        try (Statement statement = statement(); ResultSet rows = statement.executeQuery("DESCRIBE " + quote(base))) {
            while (rows.next()) {
                columns.put(rows.getString("column_name"), rows.getString("column_type"));
            }
        } catch (SQLException e) {
            throw failure(e, Code.SQL_ERROR, "The table could not be described.");
        } finally {
            running = null;
        }
        return columns;
    }

    private Statement statement() throws SQLException {
        Statement statement = duck.connection().createStatement();
        running = statement;
        return statement;
    }

    private void execute(String sql, List<Object> values) throws TransformationException {
        try (PreparedStatement statement = duck.connection().prepareStatement(sql)) {
            running = statement;
            for (int i = 0; i < values.size(); i++) {
                statement.setObject(i + 1, values.get(i));
            }
            statement.execute();
        } catch (SQLException e) {
            throw failure(e, Code.SQL_ERROR, "The transformation could not be carried out.");
        } finally {
            running = null;
        }
    }

    /** Classifies a DuckDB error without passing its text on. */
    static TransformationException failure(SQLException e, Code fallback, String message) {
        String text = String.valueOf(e.getMessage());
        if (text.contains("Interrupt")) {
            return new TransformationException(Code.INTERRUPTED, "The work was stopped.");
        }
        if (text.contains("Out of Memory") || text.contains("No space left") || text.contains("could not allocate")) {
            return new TransformationException(Code.RESOURCE_EXHAUSTED,
                    "The engine ran out of memory or scratch space.");
        }
        if (text.contains("Permission Error")) {
            return new TransformationException(Code.SQL_REFUSED, "The query may not access files or the network.");
        }
        if (text.contains("Binder Error") && text.contains("column")) {
            return new TransformationException(Code.COLUMN_UNKNOWN, "The query names a column that does not exist.");
        }
        if (text.contains("Conversion Error") || text.contains("Could not convert")) {
            return new TransformationException(Code.TYPE_MISMATCH, "A value could not be converted to the requested type.");
        }
        return new TransformationException(fallback, message);
    }

    static String duckType(FieldType type) {
        return switch (type) {
            case BOOLEAN -> "BOOLEAN";
            case INTEGER -> "BIGINT";
            case NUMBER -> "DOUBLE";
            case DATE -> "DATE";
            case TIMESTAMP -> "TIMESTAMP";
            case OBJECT, ARRAY -> "JSON";
            case STRING, BINARY, UNKNOWN -> "VARCHAR";
        };
    }

    static FieldType fieldType(String duckType) {
        return duckType.equalsIgnoreCase("JSON") ? FieldType.OBJECT : ParquetFormatProvider.typeOf(duckType);
    }

    /** The text form of a loaded value: nested values as JSON, numbers in plain notation. */
    private static String text(Object value) {
        if (value == null || value instanceof String) {
            return (String) value;
        }
        if (value instanceof BigDecimal decimal) {
            return decimal.toPlainString();
        }
        if (value instanceof Map<?, ?> || value instanceof List<?>) {
            return JSON.writeValueAsString(value);
        }
        return value.toString();
    }

    static String quote(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }

    /** A column name for a safe message: at most 64 characters, without control characters. */
    private static String safe(String column) {
        String cut = column.length() > 64 ? column.substring(0, 64) + "…" : column;
        return cut.replaceAll("\\p{Cntrl}", "?");
    }

    /** Streams a table's rows; values that are not plain Java values become text. */
    private final class TableReader implements RecordReader {
        private final Statement statement;
        private final ResultSet rows;
        private final List<String> names = new ArrayList<>();
        private long row;

        TableReader(Statement statement, ResultSet rows) throws SQLException {
            this.statement = statement;
            this.rows = rows;
            ResultSetMetaData meta = rows.getMetaData();
            for (int i = 1; i <= meta.getColumnCount(); i++) {
                names.add(meta.getColumnLabel(i));
            }
        }

        @Override
        public Optional<DataRecord> next() throws IOException {
            try {
                if (!rows.next()) {
                    return Optional.empty();
                }
                Map<String, Object> values = new LinkedHashMap<>();
                for (int i = 0; i < names.size(); i++) {
                    values.put(names.get(i), plain(rows.getObject(i + 1)));
                }
                return Optional.of(new DataRecord(++row, values));
            } catch (SQLException e) {
                throw new IOException("the table could not be read", e);
            }
        }

        private Object plain(Object value) {
            if (value == null || value instanceof String || value instanceof Boolean || value instanceof Long
                    || value instanceof Integer || value instanceof Short || value instanceof Byte
                    || value instanceof Double || value instanceof Float || value instanceof BigDecimal
                    || value instanceof BigInteger) {
                return value;
            }
            return value.toString();
        }

        @Override
        public void close() throws IOException {
            try {
                rows.close();
                statement.close();
            } catch (SQLException e) {
                throw new IOException("the table reader could not be closed", e);
            }
        }
    }
}
