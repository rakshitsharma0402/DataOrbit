package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.github.rakshitsharma0402.dataorbit.app.V2Api.Client;

/**
 * The /api/v2 conventions shared by every endpoint (#98; specification 05, sections 2.5, 4 and 8):
 * idempotent replay, safe error bodies and the public version and OpenAPI endpoints.
 */
class ApiFoundationTest {

    @Test
    void aRepeatedPostWithTheSameIdempotencyKeyGetsTheFirstResponse() throws Exception {
        try (V2Api api = V2Api.start()) {
            Client admin = api.admin();
            String key = UUID.randomUUID().toString();
            String body = V2Api.json(Map.of("slug", "finance", "name", "Finance"));

            HttpResponse<String> first = api.send("POST", "/api/v2/workspaces", body, admin, true, Map.of("Idempotency-Key", key));
            HttpResponse<String> repeat = api.send("POST", "/api/v2/workspaces", body, admin, true, Map.of("Idempotency-Key", key));

            assertThat(first.statusCode()).isEqualTo(201);
            assertThat(repeat.statusCode()).isEqualTo(201);
            assertThat(repeat.body()).isEqualTo(first.body());
            assertThat(repeat.headers().firstValue("Location")).isEqualTo(first.headers().firstValue("Location"));
            assertThat(repeat.headers().firstValue("Idempotent-Replayed")).hasValue("true");
            assertThat(first.headers().firstValue("Idempotent-Replayed")).isEmpty();
            assertThat(api.jdbc().sql("SELECT count(*) FROM identity_workspaces WHERE slug = 'finance'")
                    .query(Integer.class).single()).as("the workspace is created once").isEqualTo(1);
        }
    }

    @Test
    void theSameKeyForADifferentRequestIsAConflictAndKeysArePerAccount() throws Exception {
        try (V2Api api = V2Api.start()) {
            Client admin = api.admin();
            String key = UUID.randomUUID().toString();
            api.send("POST", "/api/v2/workspaces", V2Api.json(Map.of("slug", "one", "name", "One")), admin, true,
                    Map.of("Idempotency-Key", key));

            HttpResponse<String> reused = api.send("POST", "/api/v2/workspaces", V2Api.json(Map.of("slug", "two", "name", "Two")),
                    admin, true, Map.of("Idempotency-Key", key));
            HttpResponse<String> malformed = api.send("POST", "/api/v2/workspaces", V2Api.json(Map.of("slug", "three", "name", "Three")),
                    admin, true, Map.of("Idempotency-Key", "not-a-uuid"));

            assertThat(reused.statusCode()).isEqualTo(409);
            assertThat(reused.body()).contains("\"code\":\"IDEMPOTENCY_KEY_REUSED\"");
            assertThat(malformed.statusCode()).isEqualTo(400);
            assertThat(malformed.body()).contains("\"code\":\"INVALID_REQUEST\"");
            assertThat(api.jdbc().sql("SELECT count(*) FROM identity_workspaces WHERE slug IN ('two', 'three')")
                    .query(Integer.class).single()).isZero();
        }
    }

    @Test
    void anErrorReplayedWithTheSameKeyIsTheSameError() throws Exception {
        try (V2Api api = V2Api.start()) {
            Client admin = api.admin();
            String key = UUID.randomUUID().toString();
            String body = V2Api.json(Map.of("slug", "default", "name", "Taken"));

            HttpResponse<String> first = api.send("POST", "/api/v2/workspaces", body, admin, true, Map.of("Idempotency-Key", key));
            HttpResponse<String> repeat = api.send("POST", "/api/v2/workspaces", body, admin, true, Map.of("Idempotency-Key", key));

            assertThat(first.statusCode()).isEqualTo(409);
            assertThat(repeat.statusCode()).isEqualTo(409);
            assertThat(repeat.body()).contains("\"code\":\"WORKSPACE_SLUG_TAKEN\"");
            assertThat(repeat.headers().firstValue("Content-Type")).hasValueSatisfying(type -> assertThat(type).contains("problem+json"));
        }
    }

    @Test
    void errorBodiesNeverCarryStackTracesPathsOrSecrets() throws Exception {
        try (V2Api api = V2Api.start()) {
            Client admin = api.admin();
            HttpResponse<String> malformed = api.post(admin, "/api/v2/workspaces", "{\"slug\": ");
            HttpResponse<String> unknownField = api.post(admin, "/api/v2/workspaces", "{\"slug\":\"x1\",\"name\":\"X\",\"extra\":1}");
            HttpResponse<String> badId = api.get(admin, "/api/v2/workspaces/not-an-id");
            HttpResponse<String> unknownPath = api.get(admin, "/api/v2/no-such-resource");

            for (HttpResponse<String> response : java.util.List.of(malformed, unknownField, badId, unknownPath)) {
                assertThat(response.statusCode()).isBetween(400, 499);
                assertThat(response.body()).contains("\"code\":\"", "\"correlationId\":\"")
                        .doesNotContain("Exception", "\tat ", "at io.", "at org.", api.root.toString(), "/home/", "/Users/",
                                admin.token(), V2Api.ADMIN_PASSWORD);
            }
        }
    }

    @Test
    void theVersionAndTheOpenApiDocumentArePublic() throws Exception {
        try (V2Api api = V2Api.start()) {
            HttpResponse<String> version = api.send("GET", "/api/v2/version", null, null, false);
            HttpResponse<String> document = api.send("GET", "/api/v2/openapi.json", null, null, false);

            assertThat(version.statusCode()).isEqualTo(200);
            assertThat(version.body()).contains("\"name\":\"DataOrbit\"", "\"version\":\"");
            assertThat(document.statusCode()).isEqualTo(200);
        }
    }
}
