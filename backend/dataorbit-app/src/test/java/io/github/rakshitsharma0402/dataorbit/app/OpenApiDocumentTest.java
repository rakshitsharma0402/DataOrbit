package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/**
 * The OpenAPI document generated from the code must equal the committed {@code docs/api/openapi-v2.json}
 * (specification 05, section 7), so every API change shows up in the pull request that makes it.
 * After an intended change, regenerate it with
 * {@code mvn -f backend/pom.xml -pl dataorbit-app verify -Dtest=OpenApiDocumentTest -Dopenapi.write=true}.
 */
class OpenApiDocumentTest {

    static final Path COMMITTED = Path.of("..", "..", "docs", "api", "openapi-v2.json");

    @Test
    void theGeneratedDocumentMatchesTheCommittedOne() throws Exception {
        try (V2Api api = V2Api.start()) {
            HttpResponse<String> response = api.send("GET", "/api/v2/openapi.json", null, null, false);
            assertThat(response.statusCode()).isEqualTo(200);
            String generated = response.body().strip() + "\n";

            if (Boolean.getBoolean("openapi.write")) {
                Files.createDirectories(COMMITTED.getParent());
                Files.writeString(COMMITTED, generated, StandardCharsets.UTF_8);
            }
            assertThat(Files.exists(COMMITTED)).as("docs/api/openapi-v2.json is committed").isTrue();
            assertThat(generated)
                    .as("docs/api/openapi-v2.json is out of date; regenerate it with -Dopenapi.write=true")
                    .isEqualTo(Files.readString(COMMITTED, StandardCharsets.UTF_8));
        }
    }

    @Test
    void everyEndpointDocumentsItsErrorsAndTheDocumentIsPublic() throws Exception {
        try (V2Api api = V2Api.start()) {
            String document = api.send("GET", "/api/v2/openapi.json", null, null, false).body();

            assertThat(document).contains("\"openapi\" : \"3.1", "\"/api/v2/session\"", "\"/api/v2/workspaces/{workspaceId}/members\"",
                    "\"x-permission\" : \"members.manage\"", "\"LAST_ADMINISTRATOR\"", "\"IDEMPOTENCY_KEY_REUSED\"",
                    "\"Problem\"", "application/problem+json", "\"/api/v2/version\"");
            assertThat(document).doesNotContain("/api/v1/", "127.0.0.1");
        }
    }
}
