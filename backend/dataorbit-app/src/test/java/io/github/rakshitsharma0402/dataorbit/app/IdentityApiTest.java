package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import io.github.rakshitsharma0402.dataorbit.app.V2Api.Client;
import io.github.rakshitsharma0402.dataorbit.configuration.InvalidStartupSettingException;

/**
 * Accounts, sessions, CSRF, rate limiting, workspaces and roles over real HTTP (#97), each test on
 * its own temporary schema.
 */
@ExtendWith(OutputCaptureExtension.class)
class IdentityApiTest {

    private static final String PASSWORD = "member-password-5678";

    @Test
    void theFirstAdministratorIsCreatedAndAdministersTheDefaultWorkspace() throws Exception {
        try (V2Api api = V2Api.start()) {
            HttpResponse<String> login = api.login(V2Api.ADMIN, V2Api.ADMIN_PASSWORD);

            assertThat(login.statusCode()).isEqualTo(200);
            assertThat(login.body()).contains("\"platformAdmin\":true", "\"slug\":\"default\"", "\"role\":\"ADMINISTRATOR\"");
            assertThat(api.jdbc().sql("SELECT count(*) FROM identity_accounts").query(Integer.class).single()).isEqualTo(1);
        }
    }

    @Test
    void passwordsAreStoredOnlyAsAnAdaptiveHashAndNeverShown(CapturedOutput output) throws Exception {
        try (V2Api api = V2Api.start()) {
            Client admin = api.admin();
            api.createAccount(admin, "ada", PASSWORD);
            api.login("ada", "a-wrong-password-999");

            List<String> hashes = api.jdbc().sql("SELECT password_hash FROM identity_accounts").query(String.class).list();
            assertThat(hashes).hasSize(2).allSatisfy(hash -> assertThat(hash)
                    .matches("pbkdf2-sha256\\$100000\\$[A-Za-z0-9_-]{22}\\$[A-Za-z0-9_-]{43}")
                    .doesNotContain(PASSWORD, V2Api.ADMIN_PASSWORD));
            assertThat(api.get(admin, "/api/v2/accounts").body()).doesNotContain(PASSWORD, "password", "pbkdf2");
            String outbox = String.join("\n", api.jdbc().sql("SELECT payload::text FROM platform_outbox").query(String.class).list());
            assertThat(outbox).doesNotContain(PASSWORD, V2Api.ADMIN_PASSWORD, "pbkdf2");
        }
        assertThat(output.getAll()).doesNotContain(PASSWORD, V2Api.ADMIN_PASSWORD, "a-wrong-password-999");
    }

    @Test
    void usernamesAreUniqueCaseInsensitively() throws Exception {
        try (V2Api api = V2Api.start()) {
            Client admin = api.admin();
            api.createAccount(admin, "Grace", PASSWORD);

            HttpResponse<String> duplicate = api.post(admin, "/api/v2/accounts",
                    V2Api.json(Map.of("username", "gRACE", "displayName", "Other", "password", PASSWORD)));

            assertThat(duplicate.statusCode()).isEqualTo(409);
            assertThat(duplicate.body()).contains("\"code\":\"USERNAME_TAKEN\"");
            assertThat(api.login("GRACE", PASSWORD).statusCode()).as("sign-in ignores case").isEqualTo(200);
        }
    }

    @Test
    void theSessionCookieIsHttpOnlyStrictAndOnlyItsHashIsStored() throws Exception {
        try (V2Api api = V2Api.start()) {
            HttpResponse<String> login = api.login(V2Api.ADMIN, V2Api.ADMIN_PASSWORD);
            String cookie = login.headers().allValues("Set-Cookie").stream()
                    .filter(header -> header.startsWith("DATAORBIT_SESSION=")).findFirst().orElseThrow();
            String token = V2Api.sessionCookie(login);

            assertThat(cookie).contains("HttpOnly", "SameSite=Strict", "Path=/api").doesNotContain("Secure");
            List<String> stored = api.jdbc().sql("SELECT session_id || ' ' || csrf_token_hash FROM identity_sessions")
                    .query(String.class).list();
            assertThat(stored).hasSize(1).allSatisfy(row -> assertThat(row)
                    .doesNotContain(token, V2Api.csrf(login.body())).matches("[0-9a-f]{64} [0-9a-f]{64}"));
        }
    }

    @Test
    void theCookieIsSecureBehindTls() throws Exception {
        try (V2Api api = V2Api.start("server.forward-headers-strategy=native")) {
            HttpResponse<String> login = api.http.send(java.net.http.HttpRequest.newBuilder(
                            java.net.URI.create(api.base + "/api/v2/session"))
                    .header("Content-Type", "application/json")
                    .header("X-Forwarded-Proto", "https")
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString(
                            V2Api.json(Map.of("username", V2Api.ADMIN, "password", V2Api.ADMIN_PASSWORD))))
                    .build(), HttpResponse.BodyHandlers.ofString());

            assertThat(login.headers().allValues("Set-Cookie")).anySatisfy(header -> assertThat(header)
                    .startsWith("DATAORBIT_SESSION=").contains("Secure", "HttpOnly", "SameSite=Strict"));
        }
    }

    @Test
    void unsafeRequestsWithoutAValidCsrfTokenAreRefused() throws Exception {
        try (V2Api api = V2Api.start()) {
            Client admin = api.admin();
            String body = V2Api.json(Map.of("slug", "sales", "name", "Sales"));

            HttpResponse<String> missing = api.send("POST", "/api/v2/workspaces", body, admin, false);
            HttpResponse<String> wrong = api.send("POST", "/api/v2/workspaces", body, new Client(admin.token(), "forged"), true);
            HttpResponse<String> logoutWithoutToken = api.send("DELETE", "/api/v2/session", null, admin, false);

            for (HttpResponse<String> refused : List.of(missing, wrong, logoutWithoutToken)) {
                assertThat(refused.statusCode()).isEqualTo(403);
                assertThat(refused.headers().firstValue("Content-Type")).hasValueSatisfying(
                        type -> assertThat(type).startsWith("application/problem+json"));
                assertThat(refused.body()).contains("\"code\":\"CSRF_TOKEN_INVALID\"", "\"correlationId\":\"");
            }
            assertThat(api.post(admin, "/api/v2/workspaces", body).statusCode()).isEqualTo(201);
        }
    }

    @Test
    void unsafeRequestsFromAnotherOriginAreRefused() throws Exception {
        try (V2Api api = V2Api.start()) {
            Client admin = api.admin();
            HttpResponse<String> response = api.http.send(java.net.http.HttpRequest.newBuilder(
                            java.net.URI.create(api.base + "/api/v2/workspaces"))
                    .header("Content-Type", "application/json")
                    .header("Origin", "http://evil.example.com")
                    .header("Cookie", "DATAORBIT_SESSION=" + admin.token())
                    .header("X-CSRF-Token", admin.csrf())
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString("{\"slug\":\"x\",\"name\":\"X\"}"))
                    .build(), HttpResponse.BodyHandlers.ofString());

            assertThat(response.statusCode()).isEqualTo(403);
        }
    }

    @Test
    void repeatedFailedSignInsAreRateLimitedWithRetryAfter() throws Exception {
        try (V2Api api = V2Api.start("dataorbit.identity.login-max-failures-per-username=3")) {
            for (int i = 0; i < 3; i++) {
                HttpResponse<String> failed = api.login(V2Api.ADMIN, "not-the-password-" + i);
                assertThat(failed.statusCode()).isEqualTo(401);
                assertThat(failed.body()).contains("\"code\":\"INVALID_CREDENTIALS\"");
            }

            HttpResponse<String> limited = api.login(V2Api.ADMIN, V2Api.ADMIN_PASSWORD);

            assertThat(limited.statusCode()).as("even the right password waits").isEqualTo(429);
            assertThat(limited.body()).contains("\"code\":\"LOGIN_RATE_LIMITED\"");
            long retryAfter = Long.parseLong(limited.headers().firstValue("Retry-After").orElseThrow());
            assertThat(retryAfter).isBetween(1L, 15L * 60);
            assertThat(api.login("someone-else", "whatever-password").statusCode()).as("other names").isEqualTo(401);
        }
    }

    @Test
    void unknownNamesAndDisabledAccountsAnswerLikeAWrongPassword() throws Exception {
        try (V2Api api = V2Api.start()) {
            Client admin = api.admin();
            String id = api.createAccount(admin, "carol", PASSWORD);
            api.post(admin, "/api/v2/accounts/" + id + "/disable", null);

            HttpResponse<String> unknown = api.login("nobody", PASSWORD);
            HttpResponse<String> disabled = api.login("carol", PASSWORD);

            assertThat(unknown.statusCode()).isEqualTo(401);
            assertThat(disabled.statusCode()).isEqualTo(401);
            assertThat(V2Api.field(unknown.body(), "detail")).isEqualTo(V2Api.field(disabled.body(), "detail"));
        }
    }

    @Test
    void logoutRevokesTheSession() throws Exception {
        try (V2Api api = V2Api.start()) {
            Client admin = api.admin();
            assertThat(api.get(admin, "/api/v2/session").statusCode()).isEqualTo(200);

            HttpResponse<String> logout = api.delete(admin, "/api/v2/session");

            assertThat(logout.statusCode()).isEqualTo(204);
            assertThat(logout.headers().allValues("Set-Cookie")).anySatisfy(h -> assertThat(h).contains("Max-Age=0"));
            HttpResponse<String> after = api.get(admin, "/api/v2/session");
            assertThat(after.statusCode()).isEqualTo(401);
            assertThat(after.body()).contains("\"code\":\"SESSION_EXPIRED\"");
            assertThat(api.get(new Client("x".repeat(43), "x"), "/api/v2/session").body())
                    .contains("\"code\":\"UNAUTHENTICATED\"");
        }
    }

    @Test
    void disablingAnAccountRevokesItsSessions() throws Exception {
        try (V2Api api = V2Api.start()) {
            Client admin = api.admin();
            String id = api.createAccount(admin, "dave", PASSWORD);
            Client dave = api.signIn("dave", PASSWORD);
            assertThat(api.get(dave, "/api/v2/session").statusCode()).isEqualTo(200);

            assertThat(api.post(admin, "/api/v2/accounts/" + id + "/disable", null).statusCode()).isEqualTo(200);

            assertThat(api.get(dave, "/api/v2/session").statusCode()).isEqualTo(401);
            assertThat(api.jdbc().sql("SELECT count(*) FROM identity_sessions WHERE account_id = ?::uuid AND revoked_at IS NULL")
                    .param(id).query(Integer.class).single()).isZero();
        }
    }

    @Test
    void rolesGrantThePermissionsOfTheSpecification() throws Exception {
        try (V2Api api = V2Api.start()) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String viewerId = api.createAccount(admin, "viewer", PASSWORD);
            String memberId = api.createAccount(admin, "member", PASSWORD);
            String otherId = api.createAccount(admin, "other", PASSWORD);
            addMember(api, admin, workspace, viewerId, "VIEWER");
            addMember(api, admin, workspace, memberId, "MEMBER");
            Client viewer = api.signIn("viewer", PASSWORD);
            Client member = api.signIn("member", PASSWORD);
            String add = V2Api.json(Map.of("accountId", otherId, "role", "VIEWER"));

            // workspace.read: every role.
            for (Client client : List.of(viewer, member, admin)) {
                assertThat(api.get(client, "/api/v2/workspaces/" + workspace + "/members").statusCode()).isEqualTo(200);
            }
            // members.manage: administrators only.
            for (Client client : List.of(viewer, member)) {
                HttpResponse<String> refused = api.post(client, "/api/v2/workspaces/" + workspace + "/members", add);
                assertThat(refused.statusCode()).isEqualTo(403);
                assertThat(refused.body()).contains("\"code\":\"FORBIDDEN\"", "members.manage");
            }
            assertThat(api.post(admin, "/api/v2/workspaces/" + workspace + "/members", add).statusCode()).isEqualTo(201);
            // Creating accounts and workspaces: platform administrators only.
            assertThat(api.post(member, "/api/v2/workspaces", V2Api.json(Map.of("slug", "x", "name", "X"))).statusCode())
                    .isEqualTo(403);
            assertThat(api.get(member, "/api/v2/accounts").statusCode()).isEqualTo(403);
        }
    }

    @Test
    void aWorkspaceTheCallerIsNotAMemberOfAnswers404() throws Exception {
        try (V2Api api = V2Api.start()) {
            Client admin = api.admin();
            String outsiderId = api.createAccount(admin, "outsider", PASSWORD);
            Client outsider = api.signIn("outsider", PASSWORD);
            String workspace = api.defaultWorkspace();
            String missing = UUID.randomUUID().toString();

            for (String path : List.of("/api/v2/workspaces/" + workspace, "/api/v2/workspaces/" + workspace + "/members",
                    "/api/v2/workspaces/" + missing, "/api/v2/workspaces/not-a-uuid/members")) {
                HttpResponse<String> response = api.get(outsider, path);
                assertThat(response.statusCode()).as(path).isEqualTo(404);
                assertThat(response.body()).as(path).contains("\"code\":\"WORKSPACE_NOT_FOUND\"");
            }
            assertThat(api.get(outsider, "/api/v2/workspaces").body()).isEqualTo("{\"items\":[]}");
            assertThat(outsiderId).isNotBlank();
        }
    }

    @Test
    void aWorkspaceKeepsItsLastAdministrator() throws Exception {
        try (V2Api api = V2Api.start()) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String adminId = V2Api.field(api.get(admin, "/api/v2/session").body(), "accountId");

            HttpResponse<String> demote = api.post(admin, "/api/v2/workspaces/" + workspace + "/members/" + adminId + "/role",
                    "{\"role\":\"MEMBER\"}");
            HttpResponse<String> remove = api.delete(admin, "/api/v2/workspaces/" + workspace + "/members/" + adminId);

            assertThat(demote.statusCode()).isEqualTo(409);
            assertThat(remove.statusCode()).isEqualTo(409);
            assertThat(remove.body()).contains("\"code\":\"LAST_ADMINISTRATOR\"");
        }
    }

    @Test
    void accountAndMembershipChangesEmitIdentityEvents() throws Exception {
        try (V2Api api = V2Api.start()) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String id = api.createAccount(admin, "erin", PASSWORD);
            addMember(api, admin, workspace, id, "VIEWER");
            api.post(admin, "/api/v2/workspaces/" + workspace + "/members/" + id + "/role", "{\"role\":\"MEMBER\"}");
            api.delete(admin, "/api/v2/workspaces/" + workspace + "/members/" + id);
            api.post(admin, "/api/v2/accounts/" + id + "/disable", null);

            List<String> types = api.jdbc().sql("SELECT event_type FROM platform_outbox ORDER BY event_sequence")
                    .query(String.class).list();
            assertThat(types).containsSubsequence("identity.account.created", "identity.membership.added",
                    "identity.login.succeeded", "identity.account.created", "identity.membership.added",
                    "identity.membership.role-changed", "identity.membership.removed", "identity.account.disabled");
            String membershipEvent = api.jdbc().sql(
                    "SELECT payload::text FROM platform_outbox WHERE event_type = 'identity.membership.role-changed'")
                    .query(String.class).single();
            assertThat(membershipEvent).contains("\"workspaceId\": \"" + workspace + "\"", "\"from\": \"VIEWER\"",
                    "\"to\": \"MEMBER\"", "\"type\": \"ACCOUNT\"");
        }
    }

    @Test
    void unknownFieldsAndBadPagingAreRejected() throws Exception {
        try (V2Api api = V2Api.start()) {
            Client admin = api.admin();
            HttpResponse<String> unknown = api.post(admin, "/api/v2/workspaces", "{\"slug\":\"a\",\"name\":\"A\",\"typo\":1}");
            HttpResponse<String> tooLarge = api.get(admin, "/api/v2/accounts?size=201");
            HttpResponse<String> unknownLogin = api.send("POST", "/api/v2/session",
                    "{\"username\":\"admin\",\"password\":\"x\",\"remember\":true}", null, false);

            assertThat(unknown.statusCode()).isEqualTo(400);
            assertThat(tooLarge.statusCode()).isEqualTo(400);
            assertThat(tooLarge.body()).contains("\"field\":\"size\"");
            assertThat(unknownLogin.statusCode()).isEqualTo(400);
            assertThat(api.get(admin, "/api/v2/accounts?size=200").body())
                    .contains("\"page\":{\"number\":0,\"size\":200,\"totalItems\":1,\"totalPages\":1}");
        }
    }

    @Test
    void anUnreadablePasswordFileStopsStartupNamingOnlyTheSetting() throws Exception {
        Path missing = Path.of(System.getProperty("java.io.tmpdir"), "dataorbit-no-such-" + UUID.randomUUID());
        try (TemporarySchema schema = TemporarySchema.create()) {
            Path root = Files.createTempDirectory("dataorbit-v2-test");
            List<String> settings = new java.util.ArrayList<>(List.of(schema.flywaySettings()));
            settings.add("dataorbit.storage.root=" + root);
            settings.add("dataorbit.setup.admin-username=admin");
            settings.add("dataorbit.setup.admin-password-file=" + missing);

            assertThatThrownBy(() -> TestApplication.start(settings.toArray(String[]::new)))
                    .satisfies(e -> assertThat(setting(e).getMessage())
                            .contains("dataorbit.setup.admin-password-file")
                            .doesNotContain(missing.toString()));
        } catch (SQLException e) {
            throw e;
        }
    }

    @Test
    void anInvalidIdentitySettingStopsStartupNamingTheSetting() throws Exception {
        try (TemporarySchema schema = TemporarySchema.create()) {
            Path root = Files.createTempDirectory("dataorbit-v2-test");
            List<String> settings = new java.util.ArrayList<>(List.of(schema.flywaySettings()));
            settings.add("dataorbit.storage.root=" + root);
            settings.add("dataorbit.identity.password-hash-iterations=1000");

            assertThatThrownBy(() -> TestApplication.start(settings.toArray(String[]::new)))
                    .satisfies(e -> assertThat(setting(e).getMessage())
                            .contains("dataorbit.identity.password-hash-iterations"));
        }
    }

    private static Throwable setting(Throwable e) {
        return java.util.stream.Stream.iterate(e, java.util.Objects::nonNull, Throwable::getCause)
                .filter(InvalidStartupSettingException.class::isInstance).findFirst().orElseThrow();
    }

    private static void addMember(V2Api api, Client admin, String workspace, String accountId, String role)
            throws Exception {
        HttpResponse<String> added = api.post(admin, "/api/v2/workspaces/" + workspace + "/members",
                V2Api.json(Map.of("accountId", accountId, "role", role)));
        assertThat(added.statusCode()).as(added.body()).isEqualTo(201);
    }
}
