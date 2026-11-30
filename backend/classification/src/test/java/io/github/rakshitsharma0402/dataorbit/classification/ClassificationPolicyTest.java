package io.github.rakshitsharma0402.dataorbit.classification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import io.github.rakshitsharma0402.dataorbit.storage.api.StorageTier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ClassificationPolicyTest {

    @Test
    void defaultsAreTheHandbookThresholdsInDecimalBytes() {
        assertThat(ClassificationPolicy.DEFAULTS).isEqualTo(new ClassificationPolicy(10_000_000L, 100_000_000L));
        assertThat(ClassificationPolicy.DEFAULT_HOT_MAX_BYTES).isEqualTo(10_000_000L).isNotEqualTo(10L * 1_048_576);
        assertThat(ClassificationPolicy.DEFAULT_WARM_MAX_BYTES).isEqualTo(100_000_000L).isNotEqualTo(100L * 1_048_576);
    }

    @ParameterizedTest(name = "hot {0}, warm {1}")
    @CsvSource({"-1, 100", "-1, 0", "10, 10", "10, 9", "0, 0", "0, -1", "9223372036854775807, 9223372036854775807"})
    void rejectsANegativeHotOrAWarmNotAboveHot(long hot, long warm) {
        assertThatIllegalArgumentException().isThrownBy(() -> new ClassificationPolicy(hot, warm));
    }

    @Test
    void acceptsTheTightestValidThresholds() {
        ClassificationPolicy tightest = new ClassificationPolicy(0, 1);

        assertThat(tightest.tierFor(0)).isEqualTo(StorageTier.HOT);
        assertThat(tightest.tierFor(1)).isEqualTo(StorageTier.WARM);
        assertThat(tightest.tierFor(2)).isEqualTo(StorageTier.COLD);
    }

    @ParameterizedTest(name = "{0} bytes → {1}")
    @CsvSource({
        "0, HOT", "499, HOT", "500, HOT", "501, WARM", "699, WARM", "700, WARM", "701, COLD",
        "9223372036854775807, COLD"
    })
    void boundariesAreInclusiveForACustomPolicy(long size, StorageTier tier) {
        assertThat(new ClassificationPolicy(500, 700).tierFor(size)).isEqualTo(tier);
    }

    @Test
    void aWarmMaximumAtLongMaxLeavesNoColdSizes() {
        ClassificationPolicy noCold = new ClassificationPolicy(10, Long.MAX_VALUE);

        assertThat(noCold.tierFor(Long.MAX_VALUE)).isEqualTo(StorageTier.WARM);
    }

    @Test
    void rejectsANegativeSize() {
        assertThatIllegalArgumentException().isThrownBy(() -> ClassificationPolicy.DEFAULTS.tierFor(-1));
        assertThatIllegalArgumentException().isThrownBy(() -> ClassificationPolicy.DEFAULTS.tierFor(Long.MIN_VALUE));
    }
}
