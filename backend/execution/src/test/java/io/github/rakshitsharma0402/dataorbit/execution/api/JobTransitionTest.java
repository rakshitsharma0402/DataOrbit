package io.github.rakshitsharma0402.dataorbit.execution.api;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Specification 04, section 9: exactly the transitions T1 to T13 are allowed, nothing else. */
class JobTransitionTest {

    private static final Set<String> ALLOWED = Set.of(
            "null>QUEUED",
            "QUEUED>RUNNING", "QUEUED>CANCELLED",
            "RUNNING>RUNNING", "RUNNING>SUCCEEDED", "RUNNING>RETRY_PENDING", "RUNNING>FAILED", "RUNNING>CANCELLED",
            "RUNNING>RECOVERY_REQUIRED",
            "RETRY_PENDING>QUEUED", "RETRY_PENDING>CANCELLED",
            "RECOVERY_REQUIRED>QUEUED", "RECOVERY_REQUIRED>FAILED");

    @Test
    void everyPairOfStatesIsCheckedAndOnlyT1ToT13AreAllowed() {
        List<JobState> from = new ArrayList<>();
        from.add(null);
        from.addAll(EnumSet.allOf(JobState.class));
        int pairs = 0;
        for (JobState source : from) {
            for (JobState target : JobState.values()) {
                pairs++;
                boolean allowed = JobTransition.find(source, target).isPresent();
                assertThat(allowed).as("%s -> %s", source, target).isEqualTo(ALLOWED.contains(source + ">" + target));
                if (source != null) {
                    assertThat(source.canMoveTo(target)).isEqualTo(allowed);
                }
            }
        }
        assertThat(pairs).isEqualTo(8 * 7);
        assertThat(JobTransition.values()).hasSize(13);
    }

    @Test
    void terminalStatesNeverMoveAndActiveStatesHoldTheSlot() {
        for (JobState state : JobState.values()) {
            if (state.terminal()) {
                for (JobState target : JobState.values()) {
                    assertThat(state.canMoveTo(target)).isFalse();
                }
            }
        }
        assertThat(EnumSet.allOf(JobState.class).stream().filter(JobState::active))
                .containsExactlyInAnyOrder(JobState.QUEUED, JobState.RUNNING, JobState.RETRY_PENDING,
                        JobState.RECOVERY_REQUIRED);
    }

    @Test
    void attemptKeysAreStablePerAttemptAndDifferBetweenAttempts() {
        JobId job = new JobId(UUID.fromString("00000000-0000-0000-0000-000000000001"));
        assertThat(AttemptKeys.of(job, 1)).isEqualTo(AttemptKeys.of(job, 1));
        assertThat(AttemptKeys.of(job, 1)).isNotEqualTo(AttemptKeys.of(job, 2));
        assertThat(AttemptKeys.of(job, 1)).isNotEqualTo(AttemptKeys.of(JobId.random(), 1));
    }
}
