package io.github.rakshitsharma0402.dataorbit.status;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class StatusReadContractsTest {

    @Test
    void aPageRequestIsBounded() {
        assertThat(new PageRequest(3, 20).offset()).isEqualTo(60);
        assertThat(new PageRequest(0, PageRequest.MAX_SIZE).size()).isEqualTo(100);
        for (int[] bad : new int[][] {{-1, 20}, {0, 0}, {0, 101}}) {
            assertThatThrownBy(() -> new PageRequest(bad[0], bad[1])).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void aPageCountsItsPagesAndCopiesItsItems() {
        assertThat(new Page<>(List.of(), 0, 20, 0).totalPages()).isZero();
        assertThat(new Page<>(List.of("a"), 0, 20, 20).totalPages()).isEqualTo(1);
        assertThat(new Page<>(List.of("a"), 1, 20, 21).totalPages()).isEqualTo(2);
        assertThatThrownBy(() -> new Page<>(List.of("a", "b"), 0, 1, 2)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Page<>(List.of("a"), 0, 1, -1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void everyJobStateHasAnHonestStepWithoutPercentages() {
        for (JobState state : JobState.values()) {
            assertThat(DatasetStatus.stepFor(state)).isNotBlank().doesNotContain("%");
        }
    }

    @Test
    void aStatusHasAJobIdExactlyWhenItHasAJobState() {
        UUID id = UUID.randomUUID();
        assertThatThrownBy(() -> new DatasetStatus(id, UploadState.STAGED, Disposition.NONE, UUID.randomUUID(), null,
                null, null, null, false)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DatasetStatus(id, UploadState.STAGED, Disposition.NONE, null, JobState.PENDING,
                null, null, null, false)).isInstanceOf(IllegalArgumentException.class);
    }
}
