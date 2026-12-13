package io.github.rakshitsharma0402.dataorbit.execution.infrastructure;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Objects;

import io.github.rakshitsharma0402.dataorbit.kernel.api.ApplicationRunId;

/**
 * Exclusive runtime ownership of the database (ADR-0002).
 *
 * <p>Holds a session-level PostgreSQL advisory lock on one dedicated connection that is not part of
 * the connection pool: the lock belongs to that session, lives as long as the connection, and is
 * released by PostgreSQL if the connection or the process dies. While it is held, no other DataOrbit
 * backend can own the same database. The run ID is created only once the lock is held.
 */
public final class RuntimeOwnership implements AutoCloseable {

    /** The advisory-lock key, the bytes of "DataOrb1" (decision AR). Visible in {@code pg_locks}. */
    public static final long LOCK_KEY = 0x446174614F726231L;

    private final Connection connection;
    private final ApplicationRunId runId;
    private final String database;
    private final int backendPid;

    private RuntimeOwnership(Connection connection, String database, int backendPid) {
        this.connection = connection;
        this.database = database;
        this.backendPid = backendPid;
        this.runId = ApplicationRunId.random();
    }

    /**
     * Opens a dedicated connection and takes the lock.
     *
     * @throws RuntimeOwnershipException if another session already holds the lock
     * @throws IllegalStateException if the connection or the lock query fails
     */
    public static RuntimeOwnership acquire(String url, String username, String password) {
        Objects.requireNonNull(url, "url");
        Connection connection;
        try {
            connection = DriverManager.getConnection(url, username, password);
        } catch (SQLException e) {
            throw new IllegalStateException("could not open the runtime ownership connection", e);
        }
        try {
            connection.setAutoCommit(true);
            String database = queryString(connection, "SELECT current_database()");
            boolean locked;
            try (PreparedStatement lock = connection.prepareStatement("SELECT pg_try_advisory_lock(?)")) {
                lock.setLong(1, LOCK_KEY);
                try (ResultSet row = lock.executeQuery()) {
                    row.next();
                    locked = row.getBoolean(1);
                }
            }
            if (!locked) {
                throw new RuntimeOwnershipException(database);
            }
            int pid = Integer.parseInt(queryString(connection, "SELECT pg_backend_pid()"));
            return new RuntimeOwnership(connection, database, pid);
        } catch (SQLException | RuntimeException e) {
            closeQuietly(connection, e);
            if (e instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException("could not take the runtime ownership lock", e);
        }
    }

    /** This run's identity; it exists only while the lock is held. */
    public ApplicationRunId runId() {
        return runId;
    }

    /** The name of the owned database. */
    public String database() {
        return database;
    }

    /** The PostgreSQL backend process of the lock session. */
    public int backendPid() {
        return backendPid;
    }

    /**
     * Whether this session still holds the lock, read from {@code pg_locks}. A lost connection, a
     * terminated session or any query failure counts as not held.
     */
    public boolean stillHeld() {
        String sql = "SELECT EXISTS (SELECT 1 FROM pg_locks WHERE locktype = 'advisory' AND granted"
                + " AND pid = pg_backend_pid() AND classid::bigint = ? AND objid::bigint = ? AND objsubid = 1)";
        try (PreparedStatement check = connection.prepareStatement(sql)) {
            check.setQueryTimeout(5);
            check.setLong(1, LOCK_KEY >>> 32);
            check.setLong(2, LOCK_KEY & 0xFFFF_FFFFL);
            try (ResultSet row = check.executeQuery()) {
                return row.next() && row.getBoolean(1);
            }
        } catch (SQLException e) {
            return false;
        }
    }

    /** Releases the lock and closes the connection. Closing alone would also release it. */
    @Override
    public void close() {
        try (PreparedStatement unlock = connection.prepareStatement("SELECT pg_advisory_unlock(?)")) {
            unlock.setLong(1, LOCK_KEY);
            unlock.execute();
        } catch (SQLException ignored) {
            // The session may already be gone; closing the connection below is what matters.
        } finally {
            closeQuietly(connection, null);
        }
    }

    private static String queryString(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement(); ResultSet row = statement.executeQuery(sql)) {
            row.next();
            return row.getString(1);
        }
    }

    private static void closeQuietly(Connection connection, Exception primary) {
        try {
            connection.close();
        } catch (SQLException e) {
            if (primary != null) {
                primary.addSuppressed(e);
            }
        }
    }
}
