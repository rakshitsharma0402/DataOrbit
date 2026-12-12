package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;

import io.github.rakshitsharma0402.dataorbit.app.V2Api.Client;

/** Health and metrics endpoints (book 7.11, #96). */
class HealthAndMetricsTest {

    @Test
    void healthIsPublicAndShowsOnlyTheStatus() throws Exception {
        try (V2Api api = V2Api.start()) {
            for (String path : new String[] {"/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness"}) {
                HttpResponse<String> health = api.get(null, path);
                assertThat(health.statusCode()).as(path).isEqualTo(200);
                assertThat(health.body()).as(path).contains("\"status\":\"UP\"")
                        .doesNotContain("postgresql", "jdbc", "database", api.root.toString());
            }
        }
    }

    @Test
    void metricsNeedAPlatformAdministrator() throws Exception {
        try (V2Api api = V2Api.start()) {
            Client admin = api.admin();
            api.createAccount(admin, "member", "member-password-5678");
            Client member = api.signIn("member", "member-password-5678");

            assertThat(api.get(null, "/actuator/metrics").statusCode()).isEqualTo(401);
            assertThat(api.get(member, "/actuator/metrics").statusCode()).isEqualTo(403);
            HttpResponse<String> metrics = api.get(admin, "/actuator/metrics");
            assertThat(metrics.statusCode()).isEqualTo(200);
            assertThat(metrics.body()).contains("jvm.memory.used", "http.server.requests");
            assertThat(api.get(admin, "/actuator/env").statusCode()).as("not exposed").isEqualTo(404);
        }
    }
}
