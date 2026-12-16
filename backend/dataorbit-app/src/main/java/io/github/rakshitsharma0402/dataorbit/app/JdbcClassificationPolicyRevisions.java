package io.github.rakshitsharma0402.dataorbit.app;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import io.github.rakshitsharma0402.dataorbit.configuration.ClassificationPolicyRevisions;
import io.github.rakshitsharma0402.dataorbit.configuration.PolicyRevision;

/**
 * {@code storage_classification_policies} through JdbcClient (ADR-0001). Reading the latest revision and
 * inserting the next one happen in one short transaction; the unique revision number is the
 * database's backstop. Rows are only ever inserted (a trigger rejects any change).
 */
final class JdbcClassificationPolicyRevisions implements ClassificationPolicyRevisions {

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final Clock clock;

    JdbcClassificationPolicyRevisions(JdbcClient jdbc, TransactionTemplate transaction, Clock clock) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
        this.transaction = Objects.requireNonNull(transaction, "transaction");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public PolicyRevision recordIfChanged(long hotMaxBytes, long warmMaxBytes) {
        return transaction.execute(status -> {
            Optional<PolicyRevision> latest = jdbc.sql("""
                            SELECT policy_id, revision, hot_max_bytes, warm_max_bytes, created_at
                            FROM storage_classification_policies
                            ORDER BY revision DESC
                            LIMIT 1""")
                    .query(JdbcClassificationPolicyRevisions::revision)
                    .optional();
            if (latest.isPresent() && latest.get().hasThresholds(hotMaxBytes, warmMaxBytes)) {
                return latest.get();
            }
            PolicyRevision next = new PolicyRevision(
                    UUID.randomUUID(),
                    latest.map(r -> r.revision() + 1).orElse(1),
                    hotMaxBytes,
                    warmMaxBytes,
                    // PostgreSQL keeps microseconds; store exactly what is returned.
                    clock.instant().truncatedTo(ChronoUnit.MICROS));
            int inserted = jdbc.sql("""
                            INSERT INTO storage_classification_policies
                                (policy_id, revision, hot_max_bytes, warm_max_bytes, created_at)
                            VALUES (:policyId, :revision, :hot, :warm, :createdAt)""")
                    .param("policyId", next.policyId())
                    .param("revision", next.revision())
                    .param("hot", next.hotMaxBytes())
                    .param("warm", next.warmMaxBytes())
                    .param("createdAt", next.createdAt().atOffset(ZoneOffset.UTC))
                    .update();
            if (inserted != 1) {
                throw new IllegalStateException("recording a policy revision changed " + inserted + " rows");
            }
            return next;
        });
    }

    private static PolicyRevision revision(ResultSet row, int rowNumber) throws SQLException {
        return new PolicyRevision(
                row.getObject("policy_id", UUID.class),
                row.getInt("revision"),
                row.getLong("hot_max_bytes"),
                row.getLong("warm_max_bytes"),
                row.getObject("created_at", OffsetDateTime.class).toInstant());
    }
}
