package io.github.rakshitsharma0402.dataorbit.quality.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.quality.api.ColumnProfile;
import java.math.BigDecimal;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class ColumnStatsTest {

    @Test
    void plainDecimalsCompareExactlyLikeBigDecimal() {
        Random random = new Random(42);
        for (int i = 0; i < 100_000; i++) {
            int scaleA = random.nextInt(19);
            int scaleB = random.nextInt(19);
            long a = random.nextLong() % 1_000_000_000_000_000_000L;
            long b = random.nextInt(4) == 0 ? a : random.nextLong() % 1_000_000_000_000_000_000L;
            assertThat(Integer.signum(ColumnStats.compare(a, scaleA, b, scaleB)))
                    .as("%d e-%d vs %d e-%d", a, scaleA, b, scaleB)
                    .isEqualTo(BigDecimal.valueOf(a, scaleA).compareTo(BigDecimal.valueOf(b, scaleB)));
        }
        assertThat(ColumnStats.compare(10, 1, 1, 0)).isZero();
        assertThat(ColumnStats.compare(999_999_999_999_999_999L, 0, 1, 18)).isPositive();
    }

    @Test
    void extremesAreTheSameWhetherValuesArePlainOrNot() {
        assertThat(profile(List.of("5", "-0.50", " 12.000 ", ".5"))).isEqualTo(new String[] {"-0.50", "12.000"});
        // Exponents and long digit runs take the general path, before and after plain values.
        assertThat(profile(List.of("3", "1e3", "-2.5", "1234567890123456789")))
                .isEqualTo(new String[] {"-2.5", "1234567890123456789"});
        assertThat(profile(List.of("1e-3", "7", "0.0001"))).isEqualTo(new String[] {"0.0001", "7"});
        // Equal values keep the first one seen, as before.
        assertThat(profile(List.of("1.0", "1.00", "1"))).isEqualTo(new String[] {"1.0", "1.0"});
        assertThat(profile(List.of("2", "x", "10"))).isEqualTo(new String[] {"10", "x"});
    }

    private static String[] profile(List<String> values) {
        ColumnStats stats = new ColumnStats("c");
        FieldSlot slot = new FieldSlot("c");
        long record = 0;
        for (String value : values) {
            slot.set(++record, value);
            stats.accept(slot);
        }
        ColumnProfile profile = stats.finish(record);
        return new String[] {profile.minimum(), profile.maximum()};
    }
}
