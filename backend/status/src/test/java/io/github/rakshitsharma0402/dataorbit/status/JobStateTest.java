package io.github.rakshitsharma0402.dataorbit.status;

import static io.github.rakshitsharma0402.dataorbit.status.JobState.CLASSIFYING;
import static io.github.rakshitsharma0402.dataorbit.status.JobState.COMPLETED;
import static io.github.rakshitsharma0402.dataorbit.status.JobState.FAILED;
import static io.github.rakshitsharma0402.dataorbit.status.JobState.PENDING;
import static io.github.rakshitsharma0402.dataorbit.status.JobState.QUARANTINING;
import static io.github.rakshitsharma0402.dataorbit.status.JobState.STORING;
import static io.github.rakshitsharma0402.dataorbit.status.JobState.VALIDATING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class JobStateTest {

    /** Every allowed transition (handbook chapters 11 and 24); everything else is refused. */
    private static final Map<JobState, Set<JobState>> ALLOWED = Map.of(
            PENDING, EnumSet.of(VALIDATING, FAILED),
            VALIDATING, EnumSet.of(CLASSIFYING, QUARANTINING, FAILED),
            CLASSIFYING, EnumSet.of(STORING, FAILED),
            STORING, EnumSet.of(COMPLETED, FAILED),
            QUARANTINING, EnumSet.of(COMPLETED, FAILED),
            COMPLETED, EnumSet.noneOf(JobState.class),
            FAILED, EnumSet.noneOf(JobState.class));

    @Test
    void thereAreExactlyTheSevenApprovedStates() {
        assertThat(JobState.values()).extracting(Enum::name).containsExactly(
                "PENDING", "VALIDATING", "CLASSIFYING", "STORING", "QUARANTINING", "COMPLETED", "FAILED");
    }

    @Test
    void theFiveNonTerminalStatesAreActive() {
        assertThat(EnumSet.allOf(JobState.class)).filteredOn(JobState::isActive)
                .containsExactlyInAnyOrder(PENDING, VALIDATING, CLASSIFYING, STORING, QUARANTINING);
        assertThat(COMPLETED.isTerminal()).isTrue();
        assertThat(FAILED.isTerminal()).isTrue();
    }

    @Test
    void onlyTheApprovedTransitionsAreAllowed() {
        for (JobState from : JobState.values()) {
            for (JobState to : JobState.values()) {
                assertThat(from.canMoveTo(to))
                        .as("%s -> %s", from, to)
                        .isEqualTo(ALLOWED.get(from).contains(to));
            }
        }
    }

    @Test
    void aJobIsFinishedExactlyWhenItIsTerminal() {
        Instant now = Instant.parse("2026-12-05T10:00:00Z");
        ApplicationRunId run = ApplicationRunId.random();
        UUID job = UUID.randomUUID();
        UUID dataset = UUID.randomUUID();

        assertThatThrownBy(() -> new ProcessingJob(job, dataset, PENDING, run, null, null, now, now, now))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ProcessingJob(job, dataset, FAILED, run, null, "x", now, now, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new ProcessingJob(job, dataset, COMPLETED, run, null, null, now, now, now).claim())
                .isEqualTo(new JobClaim(dataset, job, run));
    }
}
