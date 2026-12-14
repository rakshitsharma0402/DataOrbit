package io.github.rakshitsharma0402.dataorbit.processing.infrastructure;

import io.github.rakshitsharma0402.dataorbit.processing.api.SqlInspection;
import io.github.rakshitsharma0402.dataorbit.processing.api.SqlInspector;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Parses a query with DuckDB's own parser through {@code json_serialize_sql} and walks the parsed
 * statement (specification 06, section 4): what is checked is the statement DuckDB will run, not a
 * pattern in the text. The session is in memory, holds no data, and has external access disabled and
 * its configuration locked like every other DuckDB session.
 */
public final class DuckDbSqlInspector implements SqlInspector {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MAX_ERROR_LENGTH = 300;

    @Override
    public SqlInspection inspect(String query) {
        Objects.requireNonNull(query, "query");
        String serialized;
        try (Connection connection = DriverManager.getConnection("jdbc:duckdb:")) {
            lock(connection);
            try (PreparedStatement statement = connection.prepareStatement("SELECT json_serialize_sql(?::VARCHAR)")) {
                statement.setString(1, query);
                try (ResultSet rows = statement.executeQuery()) {
                    rows.next();
                    serialized = rows.getString(1);
                }
            }
        } catch (SQLException e) {
            return SqlInspection.notSelect("The query could not be parsed.");
        }
        return inspectSerialized(serialized);
    }

    static void lock(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("SET autoinstall_known_extensions = false");
            statement.execute("SET autoload_known_extensions = false");
            statement.execute("SET enable_external_access = false");
            statement.execute("SET lock_configuration = true");
        }
    }

    static SqlInspection inspectSerialized(String serialized) {
        JsonNode root = JSON.readTree(serialized);
        if (root.path("error").asBoolean(false)) {
            String message = root.path("error_message").asString("");
            if (message.contains("Only SELECT statements")) {
                return SqlInspection.notSelect("Only a SELECT statement is allowed.");
            }
            return SqlInspection.notSelect(shorten(message.isBlank() ? "The query could not be parsed." : message));
        }
        JsonNode statements = root.path("statements");
        Set<String> tables = new TreeSet<>();
        Set<String> qualified = new TreeSet<>();
        Set<String> functions = new TreeSet<>();
        Set<String> parameters = new TreeSet<>();
        Set<String> cteNames = new TreeSet<>();
        Set<String> scalars = new TreeSet<>();
        for (JsonNode statement : statements) {
            walk(statement, tables, qualified, functions, parameters, cteNames, scalars);
        }
        tables.removeAll(cteNames);
        return new SqlInspection(null, statements.size(), tables, qualified, functions, parameters, scalars);
    }

    private static void walk(JsonNode node, Set<String> tables, Set<String> qualified, Set<String> functions,
            Set<String> parameters, Set<String> cteNames, Set<String> scalars) {
        if (node.isArray()) {
            for (JsonNode child : node) {
                walk(child, tables, qualified, functions, parameters, cteNames, scalars);
            }
            return;
        }
        if (!node.isObject()) {
            return;
        }
        String type = node.path("type").asString("");
        if ("BASE_TABLE".equals(type)) {
            String table = node.path("table_name").asString("").toLowerCase(Locale.ROOT);
            boolean hasSchema = !node.path("schema_name").asString("").isEmpty()
                    || !node.path("catalog_name").asString("").isEmpty();
            (hasSchema ? qualified : tables).add(table);
        } else if ("TABLE_FUNCTION".equals(type)) {
            functions.add(node.path("function").path("function_name").asString("").toLowerCase(Locale.ROOT));
        }
        if ("FUNCTION".equals(node.path("class").asString("")) || "AGGREGATE".equals(node.path("class").asString(""))) {
            scalars.add(node.path("function_name").asString("").toLowerCase(Locale.ROOT));
        }
        if ("PARAMETER".equals(node.path("class").asString(""))) {
            parameters.add(node.path("identifier").asString(""));
        }
        JsonNode cteMap = node.path("cte_map").path("map");
        for (JsonNode entry : cteMap) {
            cteNames.add(entry.path("key").asString("").toLowerCase(Locale.ROOT));
        }
        for (JsonNode child : node) {
            walk(child, tables, qualified, functions, parameters, cteNames, scalars);
        }
    }

    private static String shorten(String message) {
        String oneLine = message.replaceAll("\\s+", " ").trim();
        return oneLine.length() <= MAX_ERROR_LENGTH ? oneLine : oneLine.substring(0, MAX_ERROR_LENGTH) + "...";
    }
}
