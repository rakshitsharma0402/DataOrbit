package io.github.rakshitsharma0402.dataorbit.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class PolicyRevisionTest {

    private static final UUID ID = UUID.fromString("0b7e3c1e-6a8f-4c2e-9d55-0f2a4a3f9b10");
    private static final Instant AT = Instant.parse("2026-12-01T10:00:00Z");

    @Test
    void carriesARevisionAndComparesThresholds() {
        PolicyRevision revision = new PolicyRevision(ID, 1, 10, 100, AT);

        assertThat(revision.hasThresholds(10, 100)).isTrue();
        assertThat(revision.hasThresholds(10, 101)).isFalse();
        assertThat(revision.hasThresholds(11, 100)).isFalse();
    }

    @Test
    void rejectsInvalidValues() {
        assertThatNullPointerException().isThrownBy(() -> new PolicyRevision(null, 1, 10, 100, AT));
        assertThatNullPointerException().isThrownBy(() -> new PolicyRevision(ID, 1, 10, 100, null));
        assertThatIllegalArgumentException().isThrownBy(() -> new PolicyRevision(ID, 0, 10, 100, AT));
        assertThatIllegalArgumentException().isThrownBy(() -> new PolicyRevision(ID, 1, -1, 100, AT));
        assertThatIllegalArgumentException().isThrownBy(() -> new PolicyRevision(ID, 1, 100, 100, AT));
    }
}
