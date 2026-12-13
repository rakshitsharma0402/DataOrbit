package io.github.rakshitsharma0402.dataorbit.web.infrastructure;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import io.github.rakshitsharma0402.dataorbit.execution.api.JobProgressListener;
import io.github.rakshitsharma0402.dataorbit.identity.api.AuthenticationService;
import io.github.rakshitsharma0402.dataorbit.identity.api.AuthenticationService.SessionResult;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessControl;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.CorrelationId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventListener;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Permission;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Principal;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PublishedEvent;
import io.github.rakshitsharma0402.dataorbit.kernel.api.SeenEvents;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The live-update channel at {@code /api/v2/ws} (specification 05, section 6): plain JSON text
 * messages, notifications only, REST stays the source of truth.
 *
 * <ul>
 *   <li>The handshake passes {@link ApiSecurityFilter} like any {@code /api/v2} request, so it
 *       needs a valid session ({@code 401} before the upgrade otherwise); the allowed origin is
 *       checked by the endpoint registration.</li>
 *   <li>A client subscribes per workspace to topics; the server checks {@code workspace.read}
 *       when it subscribes and again before every event it sends, so an event of a workspace the
 *       account can no longer read never reaches it.</li>
 *   <li>When a session ends (sign-out, password change, account disabled) its sockets close with
 *       {@code 4401}; when a membership is removed or changed so that a subscribed workspace is no
 *       longer readable, the socket closes with {@code 4403}. Every 25 seconds the server sends a
 *       {@code ping} and checks each socket's session again.</li>
 *   <li>Measured job progress goes to sockets subscribed to {@code jobs} or {@code ingestion} of
 *       the job's workspace, in memory only: a percentage only when the handler measured one, never
 *       stored, and losing one changes nothing. Access is checked again at most every
 *       {@link #PROGRESS_ACCESS_CHECK_NANOS} nanoseconds per socket and workspace.</li>
 * </ul>
 */
public final class LiveUpdates extends TextWebSocketHandler
        implements DomainEventListener, JobProgressListener, AutoCloseable {

    /** Close code for a session that ended. */
    public static final CloseStatus SESSION_ENDED = new CloseStatus(4401, "Session ended");
    /** Close code for a workspace that can no longer be read. */
    public static final CloseStatus ACCESS_REVOKED = new CloseStatus(4403, "Access revoked");

    /** The topics a client may subscribe to, and the event domains each one carries. */
    static final Map<String, Set<String>> TOPICS = Map.of(
            "jobs", Set.of("execution"),
            "ingestion", Set.of("ingestion"),
            "assets", Set.of("catalog"),
            "pipelines", Set.of("pipelines"),
            "members", Set.of("identity"));

    static final int MAX_MESSAGE_BYTES = 8 * 1024;
    private static final int MAX_SUBSCRIPTIONS = 20;
    private static final int SEND_TIME_LIMIT_MILLIS = 10_000;
    private static final int SEND_BUFFER_BYTES = 512 * 1024;
    private static final long PING_SECONDS = 25;
    private static final String TOKEN = LiveUpdates.class.getName() + ".token";
    private static final String ACCOUNT = LiveUpdates.class.getName() + ".account";
    private static final Logger LOG = LoggerFactory.getLogger(LiveUpdates.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final AuthenticationService authentication;
    private final AccessControl access;
    private final Map<String, Socket> sockets = new ConcurrentHashMap<>();
    private final SeenEvents seen = new SeenEvents(10_000);
    private final ScheduledExecutorService pinger = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("dataorbit-live-updates").daemon(true).factory());

    public LiveUpdates(AuthenticationService authentication, AccessControl access) {
        this.authentication = Objects.requireNonNull(authentication, "authentication");
        this.access = Objects.requireNonNull(access, "access");
        pinger.scheduleWithFixedDelay(this::pingAll, PING_SECONDS, PING_SECONDS, TimeUnit.SECONDS);
    }

    /** Copies the session token and account of the (already authenticated) handshake request. */
    public HandshakeInterceptor handshake() {
        return new HandshakeInterceptor() {
            @Override
            public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler,
                    Map<String, Object> attributes) {
                if (!(request instanceof ServletServerHttpRequest servlet)) {
                    return false;
                }
                var session = CurrentSession.of(servlet.getServletRequest());
                var token = SessionCookie.token(servlet.getServletRequest());
                if (session.isEmpty() || token.isEmpty()) {
                    response.setStatusCode(org.springframework.http.HttpStatus.UNAUTHORIZED);
                    return false;
                }
                attributes.put(TOKEN, token.get());
                attributes.put(ACCOUNT, session.get().account().accountId());
                return true;
            }

            @Override
            public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler handler,
                    Exception exception) {
            }
        };
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        session.setTextMessageSizeLimit(MAX_MESSAGE_BYTES);
        sockets.put(session.getId(), new Socket(
                new ConcurrentWebSocketSessionDecorator(session, SEND_TIME_LIMIT_MILLIS, SEND_BUFFER_BYTES),
                (String) session.getAttributes().get(TOKEN), (AccountId) session.getAttributes().get(ACCOUNT)));
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sockets.remove(session.getId());
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        Socket socket = sockets.get(session.getId());
        if (socket == null) {
            return;
        }
        JsonNode request;
        try {
            request = JSON.readTree(message.getPayload());
        } catch (RuntimeException e) {
            socket.send(error("INVALID_REQUEST", null, "Messages are JSON objects."));
            return;
        }
        switch (request.path("type").asString("")) {
            case "subscribe" -> subscribe(socket, request);
            case "unsubscribe" -> unsubscribe(socket, request);
            case "pong" -> { }
            default -> socket.send(error("INVALID_REQUEST", null, "Unknown message type."));
        }
    }

    private void subscribe(Socket socket, JsonNode request) {
        WorkspaceId workspaceId = workspace(request);
        Set<String> topics = new LinkedHashSet<>();
        for (JsonNode topic : request.path("topics")) {
            topics.add(topic.asString(""));
        }
        if (workspaceId == null || topics.isEmpty() || !TOPICS.keySet().containsAll(topics)) {
            socket.send(error("INVALID_REQUEST", null, "Give a workspaceId and one or more of the topics " + TOPICS.keySet().stream().sorted().toList() + "."));
            return;
        }
        if (!stillValid(socket)) {
            socket.close(SESSION_ENDED);
            return;
        }
        if (!readable(socket.account, workspaceId)) {
            socket.send(error("FORBIDDEN", workspaceId, "This workspace cannot be read."));
            return;
        }
        if (!socket.subscriptions.containsKey(workspaceId) && socket.subscriptions.size() >= MAX_SUBSCRIPTIONS) {
            socket.send(error("INVALID_REQUEST", workspaceId, "Too many subscriptions on one connection."));
            return;
        }
        socket.subscriptions.put(workspaceId, Set.copyOf(topics));
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("type", "subscribed");
        answer.put("workspaceId", workspaceId.toString());
        answer.put("topics", topics.stream().sorted().toList());
        socket.send(answer);
    }

    private void unsubscribe(Socket socket, JsonNode request) {
        WorkspaceId workspaceId = workspace(request);
        if (workspaceId == null) {
            socket.send(error("INVALID_REQUEST", null, "Give a workspaceId."));
            return;
        }
        socket.subscriptions.remove(workspaceId);
        socket.progressAccess.remove(workspaceId);
        socket.send(Map.of("type", "unsubscribed", "workspaceId", workspaceId.toString()));
    }

    @Override
    public String name() {
        return "live-updates";
    }

    /**
     * Sends a committed event to the sockets subscribed to its workspace and topic, and ends sockets
     * whose session or access the event ended. Never throws: live updates are best effort and must
     * not hold up the outbox.
     */
    @Override
    public void on(PublishedEvent event) {
        try {
            if (!seen.firstTime(event.eventId())) {
                return;
            }
            switch (event.type()) {
                case "identity.session.ended", "identity.account.disabled" -> recheckSessions(event.subjectId());
                case "identity.membership.removed", "identity.membership.role-changed" -> recheckAccess(event);
                default -> { }
            }
            if (event.workspaceId() != null) {
                broadcast(event);
            }
        } catch (RuntimeException e) {
            LOG.warn("Live update for event {} failed", event.eventId(), e);
        }
    }

    private void broadcast(PublishedEvent event) {
        Map<String, Object> message = Map.of("type", "event", "event", event.envelope());
        for (Socket socket : sockets.values()) {
            Set<String> topics = socket.subscriptions.get(event.workspaceId());
            if (topics == null || topics.stream().noneMatch(topic -> TOPICS.get(topic).contains(event.domain()))) {
                continue;
            }
            if (readable(socket.account, event.workspaceId())) {
                socket.send(message);
            } else {
                socket.close(ACCESS_REVOKED);
            }
        }
    }

    /** Topics whose subscribers receive progress. */
    static final Set<String> PROGRESS_TOPICS = Set.of("jobs", "ingestion");
    /** How long a positive access check covers progress messages: five seconds. */
    static final long PROGRESS_ACCESS_CHECK_NANOS = TimeUnit.SECONDS.toNanos(5);

    /**
     * Sends a progress notification. Never throws and never blocks the job for long: progress is best
     * effort (specification 05, section 5.3).
     */
    @Override
    public void progressed(WorkspaceId workspaceId, JobId jobId, String step, Integer percent) {
        try {
            Map<String, Object> message = new LinkedHashMap<>();
            message.put("type", "progress");
            message.put("workspaceId", workspaceId.toString());
            message.put("jobId", jobId.toString());
            message.put("step", step);
            if (percent != null) {
                message.put("percent", percent);
            }
            long now = System.nanoTime();
            for (Socket socket : sockets.values()) {
                Set<String> topics = socket.subscriptions.get(workspaceId);
                if (topics == null || topics.stream().noneMatch(PROGRESS_TOPICS::contains)) {
                    continue;
                }
                Long checked = socket.progressAccess.get(workspaceId);
                if (checked == null || now - checked > PROGRESS_ACCESS_CHECK_NANOS) {
                    if (!readable(socket.account, workspaceId)) {
                        socket.close(ACCESS_REVOKED);
                        continue;
                    }
                    socket.progressAccess.put(workspaceId, now);
                }
                socket.send(message);
            }
        } catch (RuntimeException e) {
            LOG.debug("A progress notification failed; progress is best effort", e);
        }
    }

    private void recheckSessions(String accountId) {
        for (Socket socket : sockets.values()) {
            if (socket.account.toString().equals(accountId) && !stillValid(socket)) {
                socket.close(SESSION_ENDED);
            }
        }
    }

    private void recheckAccess(PublishedEvent event) {
        for (Socket socket : sockets.values()) {
            if (socket.account.toString().equals(event.subjectId()) && socket.subscriptions.containsKey(event.workspaceId())
                    && !readable(socket.account, event.workspaceId())) {
                socket.close(ACCESS_REVOKED);
            }
        }
    }

    /** Sends a ping to every socket and closes those whose session has ended. */
    void pingAll() {
        try {
            for (Socket socket : sockets.values()) {
                if (stillValid(socket)) {
                    socket.send(Map.of("type", "ping"));
                } else {
                    socket.close(SESSION_ENDED);
                }
            }
        } catch (RuntimeException e) {
            LOG.warn("Live update ping failed", e);
        }
    }

    private boolean stillValid(Socket socket) {
        try {
            return authentication.check(socket.token) instanceof SessionResult.Valid;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** The number of open sockets (for tests). */
    int openSockets() {
        return sockets.size();
    }

    private boolean readable(AccountId account, WorkspaceId workspaceId) {
        try {
            return access.allows(new WorkspaceContext(workspaceId, Principal.account(account), CorrelationId.random()),
                    Permission.WORKSPACE_READ);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static WorkspaceId workspace(JsonNode request) {
        try {
            return WorkspaceId.parse(request.path("workspaceId").asString(""));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Map<String, Object> error(String code, WorkspaceId workspaceId, String detail) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("type", "error");
        error.put("code", code);
        if (workspaceId != null) {
            error.put("workspaceId", workspaceId.toString());
        }
        error.put("detail", detail);
        return error;
    }

    @Override
    public void close() {
        pinger.shutdownNow();
        for (Socket socket : List.copyOf(sockets.values())) {
            socket.close(CloseStatus.GOING_AWAY);
        }
    }

    /** One open connection. */
    static final class Socket {
        final WebSocketSession session;
        final String token;
        final AccountId account;
        final Map<WorkspaceId, Set<String>> subscriptions = new ConcurrentHashMap<>();
        /** When access to a workspace was last confirmed for progress messages ({@link System#nanoTime()}). */
        final Map<WorkspaceId, Long> progressAccess = new ConcurrentHashMap<>();

        Socket(WebSocketSession session, String token, AccountId account) {
            this.session = session;
            this.token = token;
            this.account = account;
        }

        void send(Map<String, Object> message) {
            if (!session.isOpen()) {
                return;
            }
            try {
                session.sendMessage(new TextMessage(JSON.writeValueAsString(message)));
            } catch (IOException | RuntimeException e) {
                LOG.debug("Could not send to live-update socket {}; closing it", session.getId());
                close(CloseStatus.SESSION_NOT_RELIABLE);
            }
        }

        void close(CloseStatus status) {
            subscriptions.clear();
            progressAccess.clear();
            try {
                session.close(status);
            } catch (IOException | RuntimeException e) {
                LOG.debug("Closing live-update socket {} failed", session.getId());
            }
        }
    }
}
