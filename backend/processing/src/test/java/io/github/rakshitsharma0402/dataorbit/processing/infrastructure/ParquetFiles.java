package io.github.rakshitsharma0402.dataorbit.processing.infrastructure;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

/** Writes Parquet test files with an unrestricted, separate DuckDB connection. */
final class ParquetFiles {

    private ParquetFiles() {
    }

    static Path write(Path target, String select) throws SQLException {
        try (Connection connection = DriverManager.getConnection("jdbc:duckdb:");
                Statement statement = connection.createStatement()) {
            statement.execute("COPY (" + select + ") TO " + SandboxedDuckDb.literal(target.toString()) + " (FORMAT parquet)");
        }
        return target;
    }
}
