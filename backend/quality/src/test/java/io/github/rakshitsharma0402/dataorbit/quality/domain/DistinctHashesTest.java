package io.github.rakshitsharma0402.dataorbit.quality.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class DistinctHashesTest {

    @Test
    void findsDuplicatesAcrossGrowth() {
        DistinctHashes set = new DistinctHashes();
        for (int i = 0; i < 100_000; i++) {
            assertThat(set.add("value-" + i)).isTrue();
        }
        for (int i = 0; i < 100_000; i += 997) {
            assertThat(set.add("value-" + i)).isFalse();
        }
        assertThat(set.size()).isEqualTo(100_000);
    }

    @Test
    void stopsAtItsCapacity() {
        DistinctHashes set = new DistinctHashes();
        for (int i = 0; i < DistinctHashes.MAX_DISTINCT; i++) {
            set.add(Integer.toString(i));
        }
        assertThatThrownBy(() -> set.add("one more")).isInstanceOf(DistinctHashes.CapacityExceeded.class);
    }
}
