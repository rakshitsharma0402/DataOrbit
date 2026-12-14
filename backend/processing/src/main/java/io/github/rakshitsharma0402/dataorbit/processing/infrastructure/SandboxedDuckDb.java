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
    private final long maxInputBytes;

    private SandboxedDuckDb(Path scratch, Path input, long inputBytes, Connection connection, long maxInputBytes) {
        this.scratch = scratch;
        this.input = input;
        this.inputBytes = inputBytes;
        this.connection = connection;
        this.maxInputBytes = maxInputBytes;
    }


    /** Spools the stream (closing it) into a new scratch directory and opens a locked session over it. */
    static SandboxedDuckDb open(DuckDbSettings settings, InputStream content, String inputName) throws IOException {
        SandboxedDuckDb duck = open(settings);
        try {
            Path input = duck.spool(content, inputName);
            return new SandboxedDuckDb(duck.scratch, input, Files.size(input), duck.connection, duck.maxInputBytes);
        } catch (IOException | RuntimeException e) {
            duck.close();
            throw e;
        }
    }

    /** Opens a locked session over a new, empty scratch directory. */
    static SandboxedDuckDb open(DuckDbSettings settings) throws IOException {
        Files.createDirectories(settings.workDirectory());
        Path scratch = Files.createDirectory(settings.workDirectory().resolve("duckdb-" + UUID.randomUUID()));
        try {
            Connection connection = DriverManager.getConnection("jdbc:duckdb:");
            try (Statement statement = connection.createStatement()) {
                statement.execute("SET autoinstall_known_extensions = false");
                statement.execute("SET autoload_known_extensions = false");
                statement.execute("SET allowed_directories = [" + literal(scratch.toString() + "/") + "]");
                statement.execute("SET temp_directory = " + literal(scratch.resolve("spill").toString()));
                statement.execute("SET memory_limit = " + literal(settings.memoryLimit()));
                statement.execute("SET threads = " + settings.threads());
                statement.execute("SET preserve_insertion_order = true");
                statement.execute("SET enable_external_access = false");
                statement.execute("SET lock_configuration = true");
            } catch (SQLException e) {
                connection.close();
                throw e;
            }
            return new SandboxedDuckDb(scratch, null, 0, connection, settings.maxInputBytes());
        } catch (RuntimeException e) {
            delete(scratch);
            throw e;
        } catch (SQLException e) {
            delete(scratch);
            throw new IOException("DuckDB could not be started", e);
        }
    }

    /**
     * Spools a stream (closing it) into a new file of the scratch directory.
     *
     * @param name a file name this class's callers chose, never a user's file name
     * @return the spooled file
     */
    Path spool(InputStream content, String name) throws IOException {
        if (!name.matches("[a-z0-9_.-]{1,80}")) {
            throw new IllegalArgumentException("invalid scratch file name");
        }
        Path target = scratch.resolve(name);
        spool(content, target, maxInputBytes);
        return target;
    }

    /** A new file name in the scratch directory, for DuckDB to write; the file does not exist yet. */
    Path scratchFile(String name) {
        if (!name.matches("[a-z0-9_.-]{1,80}")) {
            throw new IllegalArgumentException("invalid scratch file name");
        }
        return scratch.resolve(name);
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
