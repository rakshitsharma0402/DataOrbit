package io.github.rakshitsharma0402.dataorbit.quality.domain;

import static io.github.rakshitsharma0402.dataorbit.quality.domain.Rules.range;
import static io.github.rakshitsharma0402.dataorbit.quality.domain.Rules.rule;
import static io.github.rakshitsharma0402.dataorbit.quality.domain.Rules.set;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.formats.api.DataRecord;
import io.github.rakshitsharma0402.dataorbit.quality.api.QualityEvaluation;
import io.github.rakshitsharma0402.dataorbit.quality.api.QualityOutcome;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleType;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Runs in a JVM capped at 64 MiB (surefire execution {@code bounded-memory}). */
@Tag("bounded-memory")
class QualityBoundedMemoryTest {

    private static final int ROWS = 3_000_000;

    @Test
    void evaluatesThreeUniqueRulesAndProfilesMillionsOfRecordsInBoundedMemory() {
        RecordEvaluation evaluation = new RecordEvaluation(set(
                rule(RuleType.UNIQUE, "id"),
                rule(RuleType.UNIQUE, "bucket"),
                rule(RuleType.UNIQUE, "code"),
                rule(RuleType.NOT_NULL, "text"),
                range("amount", "0", "1000000")));
        for (int i = 0; i < ROWS; i++) {
            Map<String, Object> values = new LinkedHashMap<>();
            values.put("id", "id-" + i);
            values.put("bucket", Integer.toString(i % 200_000));
            values.put("code", Integer.toString(i % 250_000));
            values.put("text", "row " + i + " of a long text column that is the same length on every row");
            values.put("amount", Integer.toString(i % 1_000_001));
            evaluation.accept(new DataRecord(i + 2L, values));
        }

        QualityEvaluation result = evaluation.finish();

        assertThat(result.rowCount()).isEqualTo(ROWS);
        // Three million distinct identifiers exceed the per-rule budget: not evaluable, not out of memory.
        assertThat(result.results().get(0).metrics()).containsEntry("reason", "TOO_MANY_DISTINCT_VALUES");
        assertThat(result.results().get(1).failingCount()).isEqualTo(ROWS - 200_000);
        assertThat(result.results().get(2).failingCount()).isEqualTo(ROWS - 250_000);
        assertThat(result.results().get(3).status()).isEqualTo(QualityOutcome.PASSED);
        assertThat(result.results().get(4).status()).isEqualTo(QualityOutcome.PASSED);
        assertThat(result.columns()).hasSize(5);
        assertThat(result.columns().get(4).maximum()).isEqualTo("1000000");
    }
}
