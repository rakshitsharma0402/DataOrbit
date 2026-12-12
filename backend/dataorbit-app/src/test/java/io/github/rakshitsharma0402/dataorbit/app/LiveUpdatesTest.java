package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import io.github.rakshitsharma0402.dataorbit.app.V2Api.Client;

/**
 * The live-update WebSocket over a real connection (#98; specification 05, sections 6 and 8):
 * handshake authentication, subscription authorization, committed events in order, no events of a
 * workspace the account cannot read, and connections that end with the session or the membership.
 */
class LiveUpdatesTest {

    private static final String PASSWORD = "member-password-5678";
    private static final Duration WAIT = Duration.ofSeconds(10);

    @Test
    void aHandshakeWithoutASessionIsRefusedBeforeTheUpgrade() throws Exception {
        try (V2Api api = V2Api.start()) {
            assertThatThrownBy(() -> connect(api, null, V2Api.ORIGIN))
                    .hasCauseInstanceOf(WebSocketHandshakeException.class)
                    .satisfies(e -> assertThat(((WebSocketHandshakeException) e.getCause()).getResponse().statusCode()).isEqualTo(401));
        }
    }

    @Test
    void aHandshakeFromAnotherOriginIsRefused() throws Exception {
        try (V2Api api = V2Api.start()) {
            Client admin = api.admin();
            assertThatThrownBy(() -> connect(api, admin, "http://evil.example"))
                    .hasCauseInstanceOf(WebSocketHandshakeException.class)
                    .satisfies(e -> assertThat(((WebSocketHandshakeException) e.getCause()).getResponse().statusCode()).isEqualTo(403));
        }
    }

    @Test
    void aSubscriberReceivesCommittedEventsOfItsWorkspaceInOrder() throws Exception {
        try (V2Api api = V2Api.start()) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            Socket socket = connect(api, admin, V2Api.ORIGIN);
            socket.send("{\"type\":\"subscribe\",\"workspaceId\":\"" + workspace + "\",\"topics\":[\"members\"]}");
            assertThat(socket.next()).contains("\"type\":\"subscribed\"", workspace, "\"members\"");

            String ada = api.createAccount(admin, "ada", PASSWORD);
            api.post(admin, "/api/v2/workspaces/" + workspace + "/members", V2Api.json(Map.of("accountId", ada, "role", "VIEWER")));
            api.post(admin, "/api/v2/workspaces/" + workspace + "/members/" + ada + "/role", V2Api.json(Map.of("role", "MEMBER")));

            String added = socket.nextEvent();
            String changed = socket.nextEvent();
            assertThat(added).contains("\"type\":\"identity.membership.added\"", "\"workspaceId\":\"" + workspace + "\"", ada);
            assertThat(changed).contains("\"type\":\"identity.membership.role-changed\"");
            assertThat(sequence(changed)).isGreaterThan(sequence(added));
            socket.close();
        }
    }

    @Test
    void aWorkspaceTheAccountCannotReadIsRefusedAndItsEventsNeverArrive() throws Exception {
        try (V2Api api = V2Api.start()) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String ada = api.createAccount(admin, "ada", PASSWORD);
            api.post(admin, "/api/v2/workspaces/" + workspace + "/members", V2Api.json(Map.of("accountId", ada, "role", "VIEWER")));
            String finance = V2Api.field(api.post(admin, "/api/v2/workspaces",
                    V2Api.json(Map.of("slug", "finance", "name", "Finance"))).body(), "workspaceId");
            Client adaClient = api.signIn("ada", PASSWORD);
            Socket socket = connect(api, adaClient, V2Api.ORIGIN);

            socket.send("{\"type\":\"subscribe\",\"workspaceId\":\"" + finance + "\",\"topics\":[\"members\"]}");
            assertThat(socket.next()).contains("\"type\":\"error\"", "\"code\":\"FORBIDDEN\"");
            socket.send("{\"type\":\"subscribe\",\"workspaceId\":\"" + workspace + "\",\"topics\":[\"members\"]}");
            assertThat(socket.next()).contains("\"type\":\"subscribed\"");

            String grace = api.createAccount(admin, "grace", PASSWORD);
            api.post(admin, "/api/v2/workspaces/" + finance + "/members", V2Api.json(Map.of("accountId", grace, "role", "VIEWER")));
            api.post(admin, "/api/v2/workspaces/" + workspace + "/members", V2Api.json(Map.of("accountId", grace, "role", "VIEWER")));

            // Events are delivered in order, so the default workspace's event comes after the finance one.
            String received = socket.nextEvent();
            assertThat(received).contains("\"workspaceId\":\"" + workspace + "\"").doesNotContain(finance);
            socket.close();
        }
    }

    @Test
    void unknownTopicsAndMalformedMessagesAreErrorsNotDisconnects() throws Exception {
        try (V2Api api = V2Api.start()) {
            Socket socket = connect(api, api.admin(), V2Api.ORIGIN);
            socket.send("{\"type\":\"subscribe\",\"workspaceId\":\"" + api.defaultWorkspace() + "\",\"topics\":[\"secrets\"]}");
            assertThat(socket.next()).contains("\"code\":\"INVALID_REQUEST\"");
            socket.send("not json");
            assertThat(socket.next()).contains("\"code\":\"INVALID_REQUEST\"");
            socket.send("{\"type\":\"subscribe\",\"workspaceId\":\"" + api.defaultWorkspace() + "\",\"topics\":[\"jobs\"]}");
            assertThat(socket.next()).contains("\"type\":\"subscribed\"");
            socket.close();
        }
    }

    @Test
    void removingTheMembershipEndsTheSubscriptionWith4403() throws Exception {
        try (V2Api api = V2Api.start()) {
            Client admin = api.admin();
            String workspace = api.defaultWorkspace();
            String ada = api.createAccount(admin, "ada", PASSWORD);
            api.post(admin, "/api/v2/workspaces/" + workspace + "/members", V2Api.json(Map.of("accountId", ada, "role", "VIEWER")));
            Socket socket = connect(api, api.signIn("ada", PASSWORD), V2Api.ORIGIN);
            socket.send("{\"type\":\"subscribe\",\"workspaceId\":\"" + workspace + "\",\"topics\":[\"members\"]}");
            assertThat(socket.next()).contains("\"type\":\"subscribed\"");

            api.delete(admin, "/api/v2/workspaces/" + workspace + "/members/" + ada);

            assertThat(socket.closeCode()).isEqualTo(4403);
        }
    }

    @Test
    void signingOutEndsTheConnectionWith4401() throws Exception {
        try (V2Api api = V2Api.start()) {
            Client admin = api.admin();
            Socket socket = connect(api, admin, V2Api.ORIGIN);
            socket.send("{\"type\":\"subscribe\",\"workspaceId\":\"" + api.defaultWorkspace() + "\",\"topics\":[\"members\"]}");
            assertThat(socket.next()).contains("\"type\":\"subscribed\"");

            assertThat(api.delete(admin, "/api/v2/session").statusCode()).isEqualTo(204);

            assertThat(socket.closeCode()).isEqualTo(4401);
        }
    }

    private static long sequence(String message) {
        return Long.parseLong(message.replaceAll("(?s).*\"sequence\":(\\d+).*", "$1"));
    }

    private static Socket connect(V2Api api, Client client, String origin) throws Exception {
        Socket socket = new Socket();
        WebSocket.Builder builder = HttpClient.newHttpClient().newWebSocketBuilder().header("Origin", origin)
                .connectTimeout(WAIT);
        if (client != null) {
            builder.header("Cookie", "DATAORBIT_SESSION=" + client.token());
        }
        try {
            socket.webSocket = builder.buildAsync(api.liveUpdates(), socket).get(WAIT.toSeconds(), TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            throw new IllegalStateException("handshake failed", e.getCause());
        }
        return socket;
    }

    /** A test client that queues text messages and records the close code. */
    private static final class Socket implements WebSocket.Listener {
        final BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        final CompletableFuture<Integer> closed = new CompletableFuture<>();
        final StringBuilder partial = new StringBuilder();
        WebSocket webSocket;

        @Override
        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            partial.append(data);
            if (last) {
                messages.add(partial.toString());
                partial.setLength(0);
            }
            ws.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket ws, int statusCode, String reason) {
            closed.complete(statusCode);
            return null;
        }

        @Override
        public void onError(WebSocket ws, Throwable error) {
            closed.completeExceptionally(error);
        }

        void send(String text) throws Exception {
            webSocket.sendText(text, true).get(WAIT.toSeconds(), TimeUnit.SECONDS);
        }

        /** The next message other than a ping. */
        String next() throws InterruptedException {
            while (true) {
                String message = messages.poll(WAIT.toSeconds(), TimeUnit.SECONDS);
                assertThat(message).as("a message arrives in time").isNotNull();
                if (!message.contains("\"type\":\"ping\"")) {
                    return message;
                }
            }
        }

        /** The next event message. */
        String nextEvent() throws InterruptedException {
            String message = next();
            assertThat(message).contains("\"type\":\"event\"");
            return message;
        }

        int closeCode() throws Exception {
            return closed.get(WAIT.toSeconds(), TimeUnit.SECONDS);
        }

        void close() throws Exception {
            webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "done").get(WAIT.toSeconds(), TimeUnit.SECONDS);
        }
    }

    @SuppressWarnings("unused")
    private static final List<String> TOPICS = List.of("jobs", "ingestion", "assets", "pipelines", "members");
}
