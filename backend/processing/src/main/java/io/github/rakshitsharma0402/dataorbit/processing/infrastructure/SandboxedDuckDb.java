package io.github.rakshitsharma0402.dataorbit.processing.infrastructure;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Comparator;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * One sandboxed DuckDB session over one spooled input (ADR-0009): an in-memory database that may
 * read only its own scratch directory, with external access disabled, extension installing and
 * autoloading off, a memory limit, a thread count, and its configuration locked. Closing it closes
 * the connection and deletes the scratch directory with the spooled input.
 */
final class SandboxedDuckDb implements AutoCloseable {

    /** Returned by {@link #spool} when the input is larger than allowed. */
    static final class InputTooLarge extends IOException {
        InputTooLarge() {
            super("the input is larger than the processing limit");
        }
    }

    private final Path scratch;
    private final Path input;
    private final long inputBytes;
    private final Connection connection;

    private SandboxedDuckDb(Path scratch, Path input, long inputBytes, Connection connection) {
        this.scratch = scratch;
        this.input = input;
        this.inputBytes = inputBytes;
        this.connection = connection;
    }

    /** Spools the stream (closing it) into a new scratch directory and opens a locked session over it. */
    static SandboxedDuckDb open(DuckDbSettings settings, InputStream content, String inputName) throws IOException {
        Files.createDirectories(settings.workDirectory());
        Path scratch = Files.createDirectory(settings.workDirectory().resolve("duckdb-" + UUID.randomUUID()));
        try {
            Path input = scratch.resolve(inputName);
            long bytes = spool(content, input, settings.maxInputBytes());
            Connection connection = DriverManager.getConnection("jdbc:duckdb:");
            try (Statement statement = connection.createStatement()) {
                statement.execute("SET autoinstall_known_extensions = false");
                statement.execute("SET autoload_known_extensions = false");
                statement.execute("SET allowed_directories = [" + literal(scratch.toString() + "/") + "]");
                statement.execute("SET temp_directory = " + literal(scratch.resolve("spill").toString()));
                statement.execute("SET memory_limit = " + literal(settings.memoryLimit()));
                statement.execute("SET threads = " + settings.threads());
                statement.execute("SET enable_external_access = false");
                statement.execute("SET lock_configuration = true");
            } catch (SQLException e) {
                connection.close();
                throw e;
            }
            return new SandboxedDuckDb(scratch, input, bytes, connection);
        } catch (IOException | RuntimeException e) {
            delete(scratch);
            throw e;
        } catch (SQLException e) {
            delete(scratch);
            throw new IOException("DuckDB could not be started", e);
        }
    }

    private static long spool(InputStream content, Path target, long max) throws IOException {
        long total = 0;
        byte[] buffer = new byte[64 * 1024];
        try (InputStream in = content;
                OutputStream out = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW)) {
            int n;
            while ((n = in.read(buffer)) >= 0) {
                total += n;
                if (total > max) {
                    throw new InputTooLarge();
                }
                out.write(buffer, 0, n);
            }
        }
        return total;
    }

    Connection connection() {
        return connection;
    }

    /** The spooled input as an SQL string literal, for {@code read_parquet}. */
    String inputLiteral() {
        return literal(input.toString());
    }

    Path input() {
        return input;
    }

    long inputBytes() {
        return inputBytes;
    }

    /** A single-quoted SQL literal. The values are paths this class made, but quotes are doubled anyway. */
    static String literal(String value) {
        return "'" + value.replace("'", "''") + "'";
    }

    @Override
    public void close() throws IOException {
        try {
            connection.close();
        } catch (SQLException e) {
            throw new IOException("DuckDB could not be closed", e);
        } finally {
            delete(scratch);
        }
    }

    private static void delete(Path directory) throws IOException {
        if (!Files.exists(directory)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(directory)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
