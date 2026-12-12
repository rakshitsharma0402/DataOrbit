package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.github.rakshitsharma0402.dataorbit.app.LiveUpdatesTest.Socket;
import io.github.rakshitsharma0402.dataorbit.app.V2Api.Client;

/**
 * The V2 Milestone 1 completion criterion (book 9.4; issue #100) over real HTTP and WebSocket: a
 * signed-in user works inside a workspace, sees live updates, and cannot read another workspace.
 */
class M1AcceptanceTest {

    private static final String PASSWORD = "member-password-5678";

    @Test
    void aSignedInUserWorksInAWorkspaceSeesLiveUpdatesAndCannotReadAnotherWorkspace() throws Exception {
        try (V2Api api = V2Api.start()) {
            // Setup by the first administrator: an account in the default workspace, and a second workspace.
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String ada = api.createAccount(admin, "ada", PASSWORD);
            api.post(admin, "/api/v2/workspaces/" + workspace + "/members", V2Api.json(Map.of("accountId", ada, "role", "MEMBER")));
            String finance = V2Api.field(api.post(admin, "/api/v2/workspaces",
                    V2Api.json(Map.of("slug", "finance", "name", "Finance"))).body(), "workspaceId");

            // 1. Ada signs in; the session lists only her workspace.
            Client client = api.signIn("ada", PASSWORD);
            HttpResponse<String> session = api.get(client, "/api/v2/session");
            assertThat(session.statusCode()).isEqualTo(200);
            assertThat(session.body()).contains(workspace).doesNotContain(finance);

            // 2. She selects the workspace and works inside it.
            assertThat(api.get(client, "/api/v2/workspaces/" + workspace).statusCode()).isEqualTo(200);
            assertThat(api.get(client, "/api/v2/workspaces/" + workspace + "/members").body()).contains("\"username\":\"ada\"");

            // 3. She receives a live update of a change in her workspace.
            Socket socket = LiveUpdatesTest.connect(api, client, V2Api.ORIGIN);
            socket.send("{\"type\":\"subscribe\",\"workspaceId\":\"" + workspace + "\",\"topics\":[\"members\"]}");
            assertThat(socket.next()).contains("\"type\":\"subscribed\"");
            String grace = api.createAccount(admin, "grace", PASSWORD);
            api.post(admin, "/api/v2/workspaces/" + workspace + "/members", V2Api.json(Map.of("accountId", grace, "role", "VIEWER")));
            assertThat(socket.nextEvent()).contains("\"type\":\"identity.membership.added\"", "\"workspaceId\":\"" + workspace + "\"",
                    "\"correlationId\":\"");

            // 4. She cannot read another workspace: its existence is not revealed, and its events are refused.
            HttpResponse<String> other = api.get(client, "/api/v2/workspaces/" + finance);
            HttpResponse<String> otherMembers = api.get(client, "/api/v2/workspaces/" + finance + "/members");
            assertThat(other.statusCode()).isEqualTo(404);
            assertThat(other.body()).contains("\"code\":\"WORKSPACE_NOT_FOUND\"").doesNotContain("Finance");
            assertThat(otherMembers.statusCode()).isEqualTo(404);
            socket.send("{\"type\":\"subscribe\",\"workspaceId\":\"" + finance + "\",\"topics\":[\"members\"]}");
            assertThat(socket.next()).contains("\"type\":\"error\"", "\"code\":\"FORBIDDEN\"");

            // Every workspace event in the outbox carries its workspace.
            assertThat(api.jdbc().sql("""
                    SELECT count(*) FROM platform_outbox
                    WHERE event_type LIKE 'identity.membership.%' AND workspace_id IS NULL
                    """).query(Integer.class).single()).isZero();
            socket.close();
        }
    }
}
