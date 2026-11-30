package io.github.rakshitsharma0402.dataorbit.storage.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class StorageTierTest {

    @Test
    void hasExactlyTheThreeApprovedTiersInOrder() {
        assertThat(StorageTier.values()).containsExactly(StorageTier.HOT, StorageTier.WARM, StorageTier.COLD);
    }
}
