package io.github.rakshitsharma0402.dataorbit.web.infrastructure;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

import io.github.rakshitsharma0402.dataorbit.identity.api.AuthenticatedSession;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCategory;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ErrorCode;
import io.github.rakshitsharma0402.dataorbit.kernel.api.IdempotencyStore;
import io.github.rakshitsharma0402.dataorbit.kernel.api.IdempotencyStore.StoredResponse;
import io.github.rakshitsharma0402.dataorbit.kernel.api.KernelErrors;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code Idempotency-Key} for {@code POST /api/v2/**} (specification 05, section 2.5). The first
 * request with a key runs normally and its response is stored for 24 hours with the hash of the
 * request. A repeat with the same key and request gets the stored response; the same key with a
 * different request gets {@code 409 IDEMPOTENCY_KEY_REUSED}. Server errors are not stored, so a
 * failed request can be retried with the same key.
 */
public final class IdempotencyFilter extends OncePerRequestFilter {

    public static final String HEADER = "Idempotency-Key";
    public static final ErrorCode IDEMPOTENCY_KEY_REUSED = new ErrorCode("IDEMPOTENCY_KEY_REUSED",
            ErrorCategory.CONFLICT, "Idempotency key reused");
    static final Duration TIME_TO_LIVE = Duration.ofHours(24);
    private static final int MAX_BODY_BYTES = 1024 * 1024;
    private static final int MAX_STORED_BYTES = 60 * 1024;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(IdempotencyFilter.class);

    private final IdempotencyStore store;
    private final Clock clock;

    public IdempotencyFilter(IdempotencyStore store, Clock clock) {
        this.store = Objects.requireNonNull(store, "store");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !"POST".equals(request.getMethod()) || request.getHeader(HEADER) == null
                || !request.getRequestURI().startsWith("/api/v2/") || streamsBytes(request);
    }

    /** Byte uploads (version content) are streamed, never buffered, so they do not take part. */
    static boolean streamsBytes(HttpServletRequest request) {
        String type = request.getContentType();
        return type != null && type.toLowerCase(java.util.Locale.ROOT).startsWith("application/octet-stream");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Optional<AuthenticatedSession> session = CurrentSession.of(request);
        if (session.isEmpty()) {
            chain.doFilter(request, response); // public endpoints (sign-in) do not take part
            return;
        }
        UUID key;
        try {
            key = UUID.fromString(request.getHeader(HEADER));
        } catch (IllegalArgumentException e) {
            Problems.write(request, response, KernelErrors.INVALID_REQUEST, "Idempotency-Key must be a UUID.");
            return;
        }
        byte[] body = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
        if (body.length > MAX_BODY_BYTES) {
            Problems.write(request, response, KernelErrors.INVALID_REQUEST, "The request body is too large.");
            return;
        }
        String hash = hash(request.getRequestURI(), body);
        var account = session.get().account().accountId();

        Optional<StoredResponse> stored = store.find(account, key, clock.instant());
        if (stored.isPresent()) {
            if (!stored.get().requestHash().equals(hash)) {
                Problems.write(request, response, IDEMPOTENCY_KEY_REUSED,
                        "This Idempotency-Key was used for a different request.");
            } else {
                replay(stored.get(), response);
            }
            return;
        }

        ContentCachingResponseWrapper caching = new ContentCachingResponseWrapper(response);
        chain.doFilter(new CachedBodyRequest(request, body), caching);
        int status = caching.getStatus();
        byte[] responseBody = caching.getContentAsByteArray();
        if (status < 500 && responseBody.length <= MAX_STORED_BYTES) {
            try {
                store.save(account, key, new StoredResponse(hash, status, document(caching, responseBody)),
                        clock.instant(), TIME_TO_LIVE);
            } catch (RuntimeException e) {
                // The request itself succeeded; without a stored response a repeat simply runs again.
                LOG.warn("Could not store the response for an Idempotency-Key", e);
            }
        }
        caching.copyBodyToResponse();
    }

    private static String document(ContentCachingResponseWrapper response, byte[] body) {
        Map<String, Object> document = new LinkedHashMap<>();
        Map<String, String> headers = new LinkedHashMap<>();
        for (String name : new String[] {HttpHeaders.LOCATION, HttpHeaders.CONTENT_TYPE}) {
            String value = response.getHeader(name);
            if (value != null) {
                headers.put(name, value);
            }
        }
        document.put("headers", headers);
        // The body is kept as text, so a replay is byte for byte the first response (JSONB reorders keys).
        document.put("body", body.length == 0 ? null : new String(body, StandardCharsets.UTF_8));
        return JSON.writeValueAsString(document);
    }

    private static void replay(StoredResponse stored, HttpServletResponse response) throws IOException {
        response.setStatus(stored.status());
        response.setHeader("Idempotent-Replayed", "true");
        if (stored.body() == null) {
            return;
        }
        JsonNode document = JSON.readTree(stored.body());
        document.path("headers").properties().forEach(entry -> response.setHeader(entry.getKey(), entry.getValue().asString()));
        JsonNode body = document.path("body");
        if (body.isString()) {
            byte[] bytes = body.asString().getBytes(StandardCharsets.UTF_8);
            response.setContentLength(bytes.length);
            response.getOutputStream().write(bytes);
        }
    }

    private static String hash(String path, byte[] body) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(("POST " + path + "\n").getBytes(StandardCharsets.UTF_8));
            digest.update(body);
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Replays the body that was read for hashing. */
    private static final class CachedBodyRequest extends HttpServletRequestWrapper {
        private final byte[] body;

        CachedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            InputStream in = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public int read() throws IOException {
                    return in.read();
                }

                @Override
                public int read(byte[] b, int off, int len) throws IOException {
                    return in.read(b, off, len);
                }

                @Override
                public boolean isFinished() {
                    return false;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException();
                }
            };
        }

        @Override
        public java.io.BufferedReader getReader() {
            return new java.io.BufferedReader(new java.io.InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }
    }
}
