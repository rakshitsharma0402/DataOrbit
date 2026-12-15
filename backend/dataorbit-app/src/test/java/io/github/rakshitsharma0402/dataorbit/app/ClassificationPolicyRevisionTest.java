package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;

import io.github.rakshitsharma0402.dataorbit.classification.ClassificationPolicy;
import io.github.rakshitsharma0402.dataorbit.configuration.PolicyRevision;

/**
 * CLS-03: a policy revision changes on restart and the historical snapshot remains exact. Real
 * application restarts on one temporary schema, with the thresholds changed between starts.
 */
class ClassificationPolicyRevisionTest {

    private static final String[] DEFAULTS = {};
    private static final String[] RAISED = {
        "dataorbit.storage.classification.hot-max-bytes=20000000", "dataorbit.storage.classification.warm-max-bytes=200000000"
    };

    @Test
    void cls03_aRestartWithChangedThresholdsAddsARevisionAndLeavesHistoryExact() throws Exception {
        try (TemporarySchema schema = TemporarySchema.create()) {
            PolicyRevision first = start(schema, DEFAULTS);
            assertThat(first.revision()).isEqualTo(1);
            assertThat(first.hasThresholds(10_000_000, 100_000_000)).isTrue();
            List<String> afterFirst = rows(schema);
            assertThat(afterFirst).hasSize(1);

            assertThat(start(schema, DEFAULTS)).as("same thresholds").isEqualTo(first);
            assertThat(rows(schema)).isEqualTo(afterFirst);

            PolicyRevision second = start(schema, RAISED);
            assertThat(second.revision()).isEqualTo(2);
            assertThat(second.hasThresholds(20_000_000, 200_000_000)).isTrue();
            assertThat(rows(schema)).hasSize(2).startsWith(afterFirst.getFirst());

            PolicyRevision third = start(schema, DEFAULTS);
            assertThat(third.revision()).as("numbers are never reused").isEqualTo(3);
            assertThat(third.policyId()).isNotEqualTo(first.policyId());
            assertThat(rows(schema)).hasSize(3).startsWith(afterFirst.getFirst());

            assertThat(start(schema, DEFAULTS)).isEqualTo(third);
            assertThat(rows(schema)).hasSize(3);
        }
    }

    /** Starts and stops the app; returns its effective revision after checking the policy bean matches it. */
    private static PolicyRevision start(TemporarySchema schema, String[] thresholds) {
        String[] settings = Stream.concat(Stream.of(schema.flywaySettings()), Stream.of(thresholds))
                .toArray(String[]::new);
        try (ConfigurableApplicationContext app = TestApplication.start(settings)) {
            PolicyRevision revision = app.getBean(PolicyRevision.class);
            assertThat(app.getBean(ClassificationPolicy.class))
                    .isEqualTo(new ClassificationPolicy(revision.hotMaxBytes(), revision.warmMaxBytes()));
            return revision;
        }
    }

    /** Every column of every revision, as text, in revision order. */
    private static List<String> rows(TemporarySchema schema) throws SQLException {
        try (Connection db = schema.connection();
                Statement statement = db.createStatement();
                ResultSet rows = statement.executeQuery(
                        "SELECT row(p.*)::text FROM storage_classification_policies p ORDER BY revision")) {
            List<String> values = new ArrayList<>();
            while (rows.next()) {
                values.add(rows.getString(1));
            }
            return values;
        }
    }
}
