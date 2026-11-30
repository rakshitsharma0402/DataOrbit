package io.github.rakshitsharma0402.dataorbit.status;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ApplicationRunIdTest {

    @Test
    void wrapsAUuidAndPrintsAsIt() {
        UUID uuid = UUID.fromString("5f1d2c3b-7e8a-4b9c-8d0e-1f2a3b4c5d6e");

        ApplicationRunId run = new ApplicationRunId(uuid);

        assertThat(run.value()).isEqualTo(uuid);
        assertThat(run).hasToString(uuid.toString()).isEqualTo(new ApplicationRunId(uuid));
    }

    @Test
    void randomIdsAreDistinct() {
        Set<ApplicationRunId> runs = new HashSet<>();
        for (int i = 0; i < 1_000; i++) {
            runs.add(ApplicationRunId.random());
        }
        assertThat(runs).hasSize(1_000);
    }

    @Test
    void rejectsNull() {
        assertThatNullPointerException().isThrownBy(() -> new ApplicationRunId(null));
    }
}
