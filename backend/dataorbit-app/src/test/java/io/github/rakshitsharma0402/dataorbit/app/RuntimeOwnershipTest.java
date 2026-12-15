package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.boot.diagnostics.FailureAnalysis;
import org.springframework.context.ConfigurableApplicationContext;

import io.github.rakshitsharma0402.dataorbit.execution.infrastructure.OwnershipWatch;
import io.github.rakshitsharma0402.dataorbit.execution.infrastructure.RuntimeOwnership;
import io.github.rakshitsharma0402.dataorbit.execution.infrastructure.RuntimeOwnershipException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ApplicationRunId;

/**
 * Exclusive runtime ownership (ADR-0002) against the real application and dataorbit_test. Each test
 * starts its applications on their own temporary schemas; the lock is per database, so they still
 * compete for it, exactly as two backends on one database would.
 */
class RuntimeOwnershipTest {

    @Test
    void startupTakesTheLockAndCreatesANewRunIdEachTime() throws Exception {
        try (TemporarySchema schema = TemporarySchema.create()) {
            ApplicationRunId first;
            try (ConfigurableApplicationContext app = TestApplication.start(schema.flywaySettings())) {
                RuntimeOwnership ownership = app.getBean(RuntimeOwnership.class);
                first = app.getBean(ApplicationRunId.class);

                assertThat(first.value()).isEqualTo(ownership.runId().value());
                assertThat(ownership.stillHeld()).isTrue();
                assertThat(ownership.database()).isEqualTo("dataorbit_test");
                try (Connection other = schema.connection()) {
                    assertThat(lockHolders(other)).containsExactly(ownership.backendPid());
                }
            }
            try (Connection other = schema.connection()) {
                assertThat(lockHolders(other)).as("released on close").isEmpty();
            }
            try (ConfigurableApplicationContext app = TestApplication.start(schema.flywaySettings())) {
                assertThat(app.getBean(ApplicationRunId.class)).isNotEqualTo(first);
            }
        }
    }

    @Test
    void theLockIsHeldOnAConnectionOutsideThePool() throws Exception {
        try (TemporarySchema schema = TemporarySchema.create();
                ConfigurableApplicationContext app = TestApplication.start(schema.flywaySettings())) {
            int lockPid = app.getBean(RuntimeOwnership.class).backendPid();
            DataSource pool = app.getBean(DataSource.class);

            for (int i = 0; i < 5; i++) {
                try (Connection pooled = pool.getConnection()) {
                    assertThat(backendPid(pooled)).isNotEqualTo(lockPid);
                }
            }
        }
    }

    @Test
    void aSecondStartIsRejectedAndTheOwnerKeepsServing() throws Exception {
        try (TemporarySchema first = TemporarySchema.create();
                TemporarySchema second = TemporarySchema.create();
                ConfigurableApplicationContext owner = TestApplication.start(first.flywaySettings())) {

            assertThatThrownBy(() -> TestApplication.start(second.flywaySettings()))
                    .hasRootCauseInstanceOf(RuntimeOwnershipException.class)
                    .rootCause()
                    .hasMessage("Another DataOrbit backend already owns database 'dataorbit_test'.");

            assertThat(owner.getBean(RuntimeOwnership.class).stillHeld()).isTrue();
            assertThat(versionStatus(owner)).isEqualTo(200);
        }
    }

    @Test
    void anotherSessionHoldingTheKeyStopsStartup() throws Exception {
        try (TemporarySchema schema = TemporarySchema.create(); Connection intruder = schema.connection()) {
            try (PreparedStatement lock = intruder.prepareStatement("SELECT pg_advisory_lock(?)")) {
                lock.setLong(1, RuntimeOwnership.LOCK_KEY);
                lock.execute();
            }

            assertThatThrownBy(() -> TestApplication.start(schema.flywaySettings()))
                    .hasRootCauseInstanceOf(RuntimeOwnershipException.class);

            try (PreparedStatement unlock = intruder.prepareStatement("SELECT pg_advisory_unlock(?)")) {
                unlock.setLong(1, RuntimeOwnership.LOCK_KEY);
                unlock.execute();
            }
            TestApplication.start(schema.flywaySettings()).close();
        }
    }

    @Test
    void losingTheLockSessionShutsTheApplicationDown() throws Exception {
        try (TemporarySchema schema = TemporarySchema.create();
                ConfigurableApplicationContext app = TestApplication.start(schema.flywaySettings());
                Connection admin = schema.connection()) {
            RuntimeOwnership ownership = app.getBean(RuntimeOwnership.class);
            OwnershipWatch watch = app.getBean(OwnershipWatch.class);
            assertThat(watch.check()).isTrue();

            try (PreparedStatement terminate = admin.prepareStatement("SELECT pg_terminate_backend(?)")) {
                terminate.setInt(1, ownership.backendPid());
                terminate.execute();
            }

            assertThat(watch.check()).isFalse();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (app.isActive() && System.nanoTime() < deadline) {
                Thread.sleep(20);
            }
            assertThat(app.isActive()).as("application closed").isFalse();
            assertThat(lockHolders(admin)).isEmpty();
        }
    }

    @Test
    void theFailureReportNamesOnlyTheDatabase() {
        FailureAnalysis analysis = new RuntimeOwnershipFailureAnalyzer()
                .analyze(new IllegalStateException(new RuntimeOwnershipException("dataorbit")));

        assertThat(analysis.getDescription())
                .isEqualTo("Another DataOrbit backend already owns database 'dataorbit'."
                        + " Only one backend may run per database (ADR-0002).");
        assertThat(analysis.getAction())
                .isEqualTo("Stop the other DataOrbit backend that uses database 'dataorbit', then start DataOrbit again.");
        assertThat(Stream.of(analysis.getDescription(), analysis.getAction()))
                .noneMatch(text -> text.contains("jdbc:") || text.contains("password"));
    }

    private static List<Integer> lockHolders(Connection connection) throws SQLException {
        String sql = "SELECT pid FROM pg_locks WHERE locktype = 'advisory' AND granted"
                + " AND classid::bigint = ? AND objid::bigint = ? AND objsubid = 1";
        try (PreparedStatement query = connection.prepareStatement(sql)) {
            query.setLong(1, RuntimeOwnership.LOCK_KEY >>> 32);
            query.setLong(2, RuntimeOwnership.LOCK_KEY & 0xFFFF_FFFFL);
            try (ResultSet rows = query.executeQuery()) {
                List<Integer> pids = new ArrayList<>();
                while (rows.next()) {
                    pids.add(rows.getInt(1));
                }
                return pids;
            }
        }
    }

    private static int backendPid(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
                ResultSet row = statement.executeQuery("SELECT pg_backend_pid()")) {
            row.next();
            return row.getInt(1);
        }
    }

    private static int versionStatus(ConfigurableApplicationContext app) throws Exception {
        String port = app.getEnvironment().getRequiredProperty("local.server.port");
        HttpResponse<Void> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v2/version")).build(),
                HttpResponse.BodyHandlers.discarding());
        return response.statusCode();
    }
}
