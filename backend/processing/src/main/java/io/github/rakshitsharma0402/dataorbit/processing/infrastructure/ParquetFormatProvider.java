package io.github.rakshitsharma0402.dataorbit.processing.infrastructure;

import io.github.rakshitsharma0402.dataorbit.formats.api.DataFormatProvider;
import io.github.rakshitsharma0402.dataorbit.formats.api.DataRecord;
import io.github.rakshitsharma0402.dataorbit.formats.api.FieldType;
import io.github.rakshitsharma0402.dataorbit.formats.api.FormatException;
import io.github.rakshitsharma0402.dataorbit.formats.api.FormatIssue;
import io.github.rakshitsharma0402.dataorbit.formats.api.FormatOptions;
import io.github.rakshitsharma0402.dataorbit.formats.api.FormatReport;
import io.github.rakshitsharma0402.dataorbit.formats.api.IssueSeverity;
import io.github.rakshitsharma0402.dataorbit.formats.api.RecordReader;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaDescriptor;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaField;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Parquet, read through embedded DuckDB (ADR-0009; specification 01: the Parquet provider lives in
 * {@code processing} because only this module may use DuckDB). Parquet keeps its metadata at the end
 * of the file, so the stream is spooled to a scratch file first; DuckDB then reads only that file in a
 * locked sandbox ({@link SandboxedDuckDb}). Validation reads every row, so damaged pages are found,
 * while DuckDB streams within its memory limit. A file DuckDB cannot read is reported as
 * {@code MALFORMED_PARQUET}; running out of DuckDB memory is an operational failure
 * ({@link IOException}), never an invalid file.
 */
public final class ParquetFormatProvider implements DataFormatProvider {

    public static final String FORMAT_ID = "parquet";
    private static final byte[] MAGIC = "PAR1".getBytes(StandardCharsets.US_ASCII);
    private static final int MAX_FIELDS = 1_000;

    enum Code {
        EMPTY_FILE(IssueSeverity.ERROR, "The file is empty."),
        MALFORMED_PARQUET(IssueSeverity.ERROR, "The file is not a readable Parquet file."),
        TOO_MANY_FIELDS(IssueSeverity.ERROR, "The file has more columns than the configured limit."),
        NO_DATA_RECORDS(IssueSeverity.WARNING, "The file has no rows.");

        final IssueSeverity severity;
        final String message;

        Code(IssueSeverity severity, String message) {
            this.severity = severity;
            this.message = message;
        }

        FormatIssue issue() {
            return new FormatIssue(name(), severity, message, null);
        }
    }

    private final DuckDbSettings settings;

    public ParquetFormatProvider(DuckDbSettings settings) {
        this.settings = Objects.requireNonNull(settings, "settings");
    }

    @Override
    public String formatId() {
        return FORMAT_ID;
    }

    @Override
    public Set<String> fileExtensions() {
        return Set.of("parquet");
    }

    @Override
    public FormatOptions options(Map<String, String> declared) {
        if (!declared.isEmpty()) {
            throw new IllegalArgumentException("parquet has no options");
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
        try (SandboxedDuckDb duck = SandboxedDuckDb.open(settings, content, "input.parquet")) {
            if (duck.inputBytes() == 0) {
                return invalid(Code.EMPTY_FILE);
            }
            if (!hasMagic(duck)) {
                return invalid(Code.MALFORMED_PARQUET);
            }
            List<String> names = new ArrayList<>();
            List<FieldType> types = new ArrayList<>();
            try (Statement statement = duck.connection().createStatement();
                    ResultSet columns = statement.executeQuery(
                            "DESCRIBE SELECT * FROM read_parquet(" + duck.inputLiteral() + ")")) {
                while (columns.next()) {
                    names.add(columns.getString("column_name"));
                    types.add(typeOf(columns.getString("column_type")));
                }
            } catch (SQLException e) {
                return failure(e);
            }
            if (names.size() > MAX_FIELDS) {
                return invalid(Code.TOO_MANY_FIELDS);
            }
            StringBuilder scan = new StringBuilder("SELECT count(*), max(hash(t))");
            for (String name : names) {
                scan.append(", count(").append(identifier(name)).append(')');
            }
            scan.append(" FROM read_parquet(").append(duck.inputLiteral()).append(") AS t");
            long rows;
            List<SchemaField> fields = new ArrayList<>();
            try (Statement statement = duck.connection().createStatement();
                    ResultSet result = statement.executeQuery(scan.toString())) {
                result.next();
                rows = result.getLong(1);
                for (int i = 0; i < names.size(); i++) {
                    long nonNull = result.getLong(3 + i);
                    fields.add(new SchemaField(names.get(i), types.get(i), nonNull < rows));
                }
            } catch (SQLException e) {
                return failure(e);
            }
            List<FormatIssue> issues = rows == 0 ? List.of(Code.NO_DATA_RECORDS.issue()) : List.of();
            return new FormatReport(true, issues, false, rows, Optional.of(new SchemaDescriptor(fields)));
        }
    }

    private static boolean hasMagic(SandboxedDuckDb duck) throws IOException {
        if (duck.inputBytes() < 2L * MAGIC.length) {
            return false;
        }
        try (RandomAccessFile file = new RandomAccessFile(duck.input().toFile(), "r")) {
            byte[] head = new byte[MAGIC.length];
            byte[] tail = new byte[MAGIC.length];
            file.readFully(head);
            file.seek(duck.inputBytes() - MAGIC.length);
            file.readFully(tail);
            return java.util.Arrays.equals(head, MAGIC) && java.util.Arrays.equals(tail, MAGIC);
        }
    }

    private static FormatReport invalid(Code code) {
        return new FormatReport(false, List.of(code.issue()), false, 0, Optional.empty());
    }

    /** DuckDB's own limits are operational failures; anything else it cannot read is a malformed file. */
    private static FormatReport failure(SQLException e) throws IOException {
        String message = String.valueOf(e.getMessage());
        if (message.startsWith("Out of Memory") || message.contains("Permission Error")
                || message.startsWith("Interrupt")) {
            throw new IOException("DuckDB could not finish reading the file", e);
        }
        return invalid(Code.MALFORMED_PARQUET);
    }

    /** Maps a DuckDB column type to a schema type. */
    static FieldType typeOf(String duckType) {
        String type = duckType.toUpperCase(Locale.ROOT);
        if (type.endsWith("]")) {
            return FieldType.ARRAY;
        }
        if (type.startsWith("STRUCT") || type.startsWith("MAP") || type.startsWith("UNION")) {
            return FieldType.OBJECT;
        }
        if (type.startsWith("DECIMAL")) {
            return FieldType.NUMBER;
        }
        if (type.startsWith("TIMESTAMP")) {
            return FieldType.TIMESTAMP;
        }
        return switch (type) {
            case "BOOLEAN" -> FieldType.BOOLEAN;
            case "TINYINT", "SMALLINT", "INTEGER", "BIGINT", "HUGEINT", "UTINYINT", "USMALLINT", "UINTEGER",
                    "UBIGINT", "UHUGEINT" -> FieldType.INTEGER;
            case "FLOAT", "DOUBLE" -> FieldType.NUMBER;
            case "DATE" -> FieldType.DATE;
            case "BLOB" -> FieldType.BINARY;
            default -> FieldType.STRING;
        };
    }

    private static String identifier(String name) {
        return "\"" + name.replace("\"", "\"\"") + "\"";
    }

    @Override
    public RecordReader openReader(InputStream content, FormatOptions options) throws IOException {
        Objects.requireNonNull(content, "content");
        SandboxedDuckDb duck = SandboxedDuckDb.open(settings, content, "input.parquet");
        try {
            Statement statement = duck.connection().createStatement();
            ResultSet rows = statement.executeQuery("SELECT * FROM read_parquet(" + duck.inputLiteral() + ")");
            return new ParquetReader(duck, statement, rows);
        } catch (SQLException e) {
            duck.close();
            throw new FormatException(Code.MALFORMED_PARQUET.issue());
        }
    }

    /** Streams DuckDB's result rows; the record's line is its one-based row number. */
    private static final class ParquetReader implements RecordReader {
        private final SandboxedDuckDb duck;
        private final Statement statement;
        private final ResultSet rows;
        private final List<String> names = new ArrayList<>();
        private long row;

        ParquetReader(SandboxedDuckDb duck, Statement statement, ResultSet rows) throws SQLException {
            this.duck = duck;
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
                    values.put(names.get(i), rows.getObject(i + 1));
                }
                return Optional.of(new DataRecord(++row, values));
            } catch (SQLException e) {
                throw new FormatException(Code.MALFORMED_PARQUET.issue());
            }
        }

        @Override
        public void close() throws IOException {
            try {
                rows.close();
                statement.close();
            } catch (SQLException e) {
                throw new IOException("DuckDB could not be closed", e);
            } finally {
                duck.close();
            }
        }
    }
}
