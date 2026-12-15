package io.github.rakshitsharma0402.dataorbit.observability.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.rakshitsharma0402.dataorbit.observability.domain.CounterChanges.Change;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CounterChangesTest {

    @Test
    void catalogEventsChangeAssetsVersionsAndStorage() {
        assertThat(CounterChanges.of("catalog.asset.registered", "a", Map.of()))
                .containsExactly(new Change("assets", 1, null, false));
        assertThat(CounterChanges.of("catalog.asset.deleted", "a", Map.of("deletedVersions", 2)))
                .containsExactly(new Change("assets", -1, null, false));
        assertThat(CounterChanges.of("catalog.asset-version.registered", "v", Map.of("sizeBytes", 1234L)))
                .containsExactly(new Change("versions", 1, null, false), new Change("storage.bytes", 1234, "v", false));
        assertThat(CounterChanges.of("catalog.asset-version.deletion-requested", "v", Map.of()))
                .containsExactly(new Change("versions", -1, null, false));
        assertThat(CounterChanges.of("catalog.asset-version.purged", "v", Map.of()))
                .containsExactly(new Change("storage.bytes", 0, "v", true));
        assertThat(CounterChanges.of("catalog.asset-version.purged", null, Map.of())).isEmpty();
    }

    @Test
    void ingestionQualityAndJobOutcomesAreCounted() {
        assertThat(CounterChanges.of("ingestion.request.completed", "r", Map.of()))
                .containsExactly(new Change("ingestion.completed", 1, null, false));
        assertThat(CounterChanges.of("ingestion.request.quarantined", "r", Map.of()))
                .containsExactly(new Change("ingestion.quarantined", 1, null, false));
        assertThat(CounterChanges.of("quality.report.recorded", "v", Map.of("outcome", "FAILED")))
                .containsExactly(new Change("quality.FAILED", 1, null, false));
        assertThat(CounterChanges.of("execution.job.failed", "j", Map.of("kind", "PIPELINE_RUN")))
                .containsExactly(new Change("jobs.failed.PIPELINE_RUN", 1, null, false));
        assertThat(CounterChanges.of("execution.job.recovery-required", "j", Map.of("kind", "EXPORT")))
                .containsExactly(new Change("jobs.recovery-required.EXPORT", 1, null, false));
    }

    @Test
    void otherEventsAreNotCounted() {
        assertThat(CounterChanges.of("execution.job.started", "j", Map.of("kind", "INGESTION"))).isEmpty();
        assertThat(CounterChanges.of("execution.job.failed", "j", Map.of())).isEmpty();
        assertThat(CounterChanges.of("quality.report.recorded", "v", Map.of())).isEmpty();
        assertThat(CounterChanges.of("identity.login.succeeded", null, Map.of())).isEmpty();
    }
}
