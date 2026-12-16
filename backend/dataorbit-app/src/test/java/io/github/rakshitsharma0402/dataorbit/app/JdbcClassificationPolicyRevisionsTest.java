package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.github.rakshitsharma0402.dataorbit.configuration.PolicyRevision;

/** The JdbcClient adapter on its own, with a fixed clock, on a migrated temporary schema. */
class JdbcClassificationPolicyRevisionsTest {

    private static final Instant T1 = Instant.parse("2026-12-01T10:00:00.123456789Z");
    private static final Instant T2 = Instant.parse("2026-12-02T08:30:00Z");

    private TemporarySchema schema;
    private JdbcClient jdbc;
    private TransactionTemplate transaction;

    @BeforeEach
    void migrate() throws SQLException {
        schema = TemporarySchema.create();
        schema.migrate();
        jdbc = JdbcClient.create(schema.dataSource());
        transaction = new TransactionTemplate(new DataSourceTransactionManager(schema.dataSource()));
    }

    @AfterEach
    void drop() throws SQLException {
        schema.close();
    }

    @Test
    void theFirstCallRecordsRevisionOneAtTheClocksTime() {
        PolicyRevision first = revisions(T1).recordIfChanged(10, 100);

        assertThat(first.revision()).isEqualTo(1);
        assertThat(first.hasThresholds(10, 100)).isTrue();
        assertThat(first.createdAt()).isEqualTo(Instant.parse("2026-12-01T10:00:00.123456Z"));
        assertThat(rows()).containsExactly(row(first));
    }

    @Test
    void sameThresholdsReuseTheLatestRevision() {
        PolicyRevision first = revisions(T1).recordIfChanged(10, 100);

        assertThat(revisions(T2).recordIfChanged(10, 100)).isEqualTo(first);
        assertThat(rows()).containsExactly(row(first));
    }

    @Test
    void changedThresholdsRecordTheNextRevisionAndNeverReuseNumbers() {
        PolicyRevision first = revisions(T1).recordIfChanged(10, 100);
        PolicyRevision second = revisions(T2).recordIfChanged(20, 100);
        PolicyRevision third = revisions(T2).recordIfChanged(10, 100);

        assertThat(second.revision()).isEqualTo(2);
        assertThat(second.createdAt()).isEqualTo(T2);
        assertThat(third.revision()).isEqualTo(3);
        assertThat(third.policyId()).isNotEqualTo(first.policyId());
        assertThat(rows()).containsExactly(row(first), row(second), row(third));
    }

    private JdbcClassificationPolicyRevisions revisions(Instant now) {
        return new JdbcClassificationPolicyRevisions(jdbc, transaction, Clock.fixed(now, ZoneOffset.UTC));
    }

    private List<String> rows() {
        return jdbc.sql("SELECT policy_id || ' ' || revision || ' ' || hot_max_bytes || ' ' || warm_max_bytes"
                        + " || ' ' || to_char(created_at AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS.US')"
                        + " FROM storage_classification_policies ORDER BY revision")
                .query(String.class)
                .list();
    }

    private static String row(PolicyRevision revision) {
        String at = revision.createdAt().toString().replace("Z", "");
        if (!at.contains(".")) {
            at = at + ".000000";
        }
        return revision.policyId() + " " + revision.revision() + " " + revision.hotMaxBytes() + " "
                + revision.warmMaxBytes() + " " + at;
    }
}
