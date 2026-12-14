package io.github.rakshitsharma0402.dataorbit.app;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Starts the real application on a temporary schema and storage root with a first administrator,
 * and talks to {@code /api/v2} over real HTTP with explicit cookies and CSRF headers.
 */
final class V2Api implements AutoCloseable {

    static final String ADMIN = "admin";
    static final String ADMIN_PASSWORD = "admin-password-1234";
    static final String ORIGIN = "http://127.0.0.1:5173";
    private static final Pattern SESSION_COOKIE = Pattern.compile("DATAORBIT_SESSION=([^;]*)");
    private static final Pattern CSRF = Pattern.compile("\"csrfToken\":\"([^\"]+)\"");

    final TemporarySchema schema;
    final Path root;
    ConfigurableApplicationContext app;
    final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    String base;

    private V2Api(TemporarySchema schema, Path root, ConfigurableApplicationContext app) {
        this.schema = schema;
        this.root = root;
        this.app = app;
        this.base = "http://127.0.0.1:" + app.getEnvironment().getProperty("local.server.port");
    }

    static V2Api start(String... settings) throws SQLException, IOException {
        TemporarySchema schema = TemporarySchema.create();
        Path root = Files.createTempDirectory("dataorbit-v2-test").toRealPath();
        Path passwordFile = Files.createTempFile("dataorbit-admin", ".txt");
        Files.writeString(passwordFile, ADMIN_PASSWORD + "\n");
        List<String> all = new ArrayList<>(List.of(schema.flywaySettings()));
        all.add("dataorbit.storage.root=" + root);
        all.add("dataorbit.setup.admin-username=" + ADMIN);
        all.add("dataorbit.setup.admin-password-file=" + passwordFile);
        all.add("dataorbit.identity.password-hash-iterations=100000");
        all.addAll(List.of(settings));
        try {
            return new V2Api(schema, root, TestApplication.start(all.toArray(String[]::new)));
        } catch (RuntimeException e) {
            schema.close();
            throw e;
        } finally {
            Files.deleteIfExists(passwordFile);
        }
    }

    /**
     * Stops the application and starts a new one on the same schema and storage root, as a restart
     * does: what the first left in the database and storage is all the second knows.
     */
    void restart(String... settings) {
        app.close();
        List<String> all = new ArrayList<>(List.of(schema.flywaySettings()));
        all.add("dataorbit.storage.root=" + root);
        all.addAll(List.of(settings));
        app = TestApplication.start(all.toArray(String[]::new));
        base = "http://127.0.0.1:" + app.getEnvironment().getProperty("local.server.port");
    }

    JdbcClient jdbc() {
        return app.getBean(JdbcClient.class);
    }

    /** A signed-in client: its session cookie and CSRF token. */
    record Client(String token, String csrf) {
    }

    HttpResponse<String> login(String username, String password) throws IOException, InterruptedException {
        return send("POST", "/api/v2/session", json(Map.of("username", username, "password", password)), null, false);
    }

    Client signIn(String username, String password) throws IOException, InterruptedException {
        HttpResponse<String> response = login(username, password);
        if (response.statusCode() != 200) {
            throw new IllegalStateException("login returned " + response.statusCode() + ": " + response.body());
        }
        return new Client(sessionCookie(response), csrf(response.body()));
    }

    Client admin() throws IOException, InterruptedException {
        return signIn(ADMIN, ADMIN_PASSWORD);
    }

    HttpResponse<String> get(Client client, String path) throws IOException, InterruptedException {
        return send("GET", path, null, client, false);
    }

    HttpResponse<String> post(Client client, String path, String json) throws IOException, InterruptedException {
        return send("POST", path, json, client, true);
    }

    HttpResponse<String> delete(Client client, String path) throws IOException, InterruptedException {
        return send("DELETE", path, null, client, true);
    }

    /** Sends a request; with {@code csrf}, adds the client's CSRF token. */
    HttpResponse<String> send(String method, String path, String json, Client client, boolean csrf)
            throws IOException, InterruptedException {
        return send(method, path, json, client, csrf, Map.of());
    }

    /** Sends a request with extra headers. */
    HttpResponse<String> send(String method, String path, String json, Client client, boolean csrf,
            Map<String, String> headers) throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + path))
                .method(method, json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json));
        if (json != null) {
            builder.header("Content-Type", "application/json");
        }
        if (client != null) {
            builder.header("Cookie", "DATAORBIT_SESSION=" + client.token());
            if (csrf) {
                builder.header("X-CSRF-Token", client.csrf());
            }
        }
        headers.forEach(builder::header);
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** Posts raw bytes as {@code application/octet-stream} with the client's CSRF token. */
    HttpResponse<String> upload(Client client, String path, byte[] body, Map<String, String> headers)
            throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + path))
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .header("Content-Type", "application/octet-stream")
                .header("Cookie", "DATAORBIT_SESSION=" + client.token())
                .header("X-CSRF-Token", client.csrf());
        headers.forEach(builder::header);
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** Sends raw bytes with a method ({@code PUT} for ingestion content) and the client's CSRF token. */
    HttpResponse<String> sendBytes(Client client, String method, String path, byte[] body, Map<String, String> headers)
            throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + path))
                .method(method, HttpRequest.BodyPublishers.ofByteArray(body))
                .header("Content-Type", "application/octet-stream")
                .header("Cookie", "DATAORBIT_SESSION=" + client.token())
                .header("X-CSRF-Token", client.csrf());
        headers.forEach(builder::header);
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** The WebSocket URI of the live-update channel. */
    URI liveUpdates() {
        return URI.create(base.replace("http://", "ws://") + "/api/v2/ws");
    }

    /** Creates an account as the administrator and returns its ID. */
    String createAccount(Client admin, String username, String password) throws IOException, InterruptedException {
        HttpResponse<String> created = post(admin, "/api/v2/accounts",
                json(Map.of("username", username, "displayName", username, "password", password)));
        if (created.statusCode() != 201) {
            throw new IllegalStateException("create account returned " + created.statusCode() + ": " + created.body());
        }
        return field(created.body(), "accountId");
    }

    /** Adds an account to a workspace with a role, as the administrator. */
    void addMember(Client admin, String workspace, String accountId, String role) throws IOException, InterruptedException {
        HttpResponse<String> added = post(admin, "/api/v2/workspaces/" + workspace + "/members",
                json(Map.of("accountId", accountId, "role", role)));
        if (added.statusCode() != 201) {
            throw new IllegalStateException("add member returned " + added.statusCode() + ": " + added.body());
        }
    }

    String defaultWorkspace() {
        return jdbc().sql("SELECT workspace_id::text FROM identity_workspaces WHERE is_default").query(String.class).single();
    }

    static String sessionCookie(HttpResponse<String> response) {
        for (String header : response.headers().allValues("Set-Cookie")) {
            Matcher matcher = SESSION_COOKIE.matcher(header);
            if (matcher.find()) {
                return matcher.group(1);
            }
        }
        throw new IllegalStateException("no session cookie");
    }

    static String csrf(String body) {
        Matcher matcher = CSRF.matcher(body);
        if (!matcher.find()) {
            throw new IllegalStateException("no csrfToken");
        }
        return matcher.group(1);
    }

    static String field(String body, String name) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(name) + "\":\"([^\"]*)\"").matcher(body);
        if (!matcher.find()) {
            throw new IllegalStateException("no " + name + " in " + body);
        }
        return matcher.group(1);
    }

    static String json(Map<String, ?> fields) {
        StringBuilder out = new StringBuilder("{");
        fields.forEach((key, value) -> {
            if (out.length() > 1) {
                out.append(',');
            }
            out.append('"').append(key).append("\":");
            if (value instanceof String text) {
                out.append('"').append(text.replace("\\", "\\\\").replace("\"", "\\\"")).append('"');
            } else {
                out.append(value);
            }
        });
        return out.append('}').toString();
    }

    @Override
    public void close() throws Exception {
        try {
            app.close();
        } finally {
            schema.close();
        }
    }
}
