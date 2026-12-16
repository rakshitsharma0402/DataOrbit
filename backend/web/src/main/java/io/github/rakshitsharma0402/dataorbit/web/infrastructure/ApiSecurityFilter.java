package io.github.rakshitsharma0402.dataorbit.web.infrastructure;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.web.filter.OncePerRequestFilter;

import io.github.rakshitsharma0402.dataorbit.identity.api.AuthenticatedSession;
import io.github.rakshitsharma0402.dataorbit.identity.api.AuthenticationService;
import io.github.rakshitsharma0402.dataorbit.identity.api.AuthenticationService.SessionResult;
import io.github.rakshitsharma0402.dataorbit.identity.api.IdentityErrors;
import io.github.rakshitsharma0402.dataorbit.identity.api.SessionLookup;
import io.github.rakshitsharma0402.dataorbit.kernel.api.KernelErrors;

/**
 * Authentication, CSRF and origin checks for {@code /api/v2/**} (specification 05, section 3), and
 * access to the management endpoints: health is public, everything else under {@code /actuator}
 * needs a platform administrator.
 *
 * <ul>
 *   <li>Unsafe methods ({@code POST}, {@code PUT}, {@code PATCH}, {@code DELETE}) from a browser
 *       origin other than the configured one get {@code 403 FORBIDDEN}.</li>
 *   <li>Every endpoint except the public ones needs a valid session cookie: {@code 401
 *       UNAUTHENTICATED}, or {@code 401 SESSION_EXPIRED} for a revoked or timed-out session.</li>
 *   <li>Unsafe methods on protected endpoints need {@code X-CSRF-Token} matching the session's token:
 *       {@code 403 CSRF_TOKEN_INVALID}.</li>
 * </ul>
 */
public final class ApiSecurityFilter extends OncePerRequestFilter {

    /** The CSRF request header. */
    public static final String CSRF_HEADER = "X-CSRF-Token";

    private static final Set<String> UNSAFE = Set.of("POST", "PUT", "PATCH", "DELETE");

    private static final Logger LOG = LoggerFactory.getLogger(ApiSecurityFilter.class);

    private final AuthenticationService authentication;
    private final String allowedOrigin;

    public ApiSecurityFilter(AuthenticationService authentication, String allowedOrigin) {
        this.authentication = Objects.requireNonNull(authentication, "authentication");
        this.allowedOrigin = Objects.requireNonNull(allowedOrigin, "allowedOrigin");
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = path(request);
        return !path.startsWith("/api/v2/") && !path.equals("/actuator") && !path.startsWith("/actuator/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String method = request.getMethod();
        String path = path(request);
        boolean unsafe = UNSAFE.contains(method);
        String origin = request.getHeader(HttpHeaders.ORIGIN);
        if (unsafe && origin != null && !origin.equals(allowedOrigin)) {
            Problems.write(request, response, KernelErrors.FORBIDDEN, "Requests from this origin are not allowed.");
            return;
        }

        Optional<String> token = SessionCookie.token(request);
        SessionResult result;
        try {
            result = token.map(authentication::authenticate).orElse(new SessionResult.Invalid(SessionLookup.UNKNOWN));
        } catch (RuntimeException e) {
            // The session store (the database) cannot be reached: answer like any other /api/v2 error
            // instead of the servlet container's default page, and let the client retry.
            LOG.warn("Session lookup failed: {}", e.getClass().getSimpleName());
            Problems.write(request, response, KernelErrors.SERVICE_UNAVAILABLE,
                    "DataOrbit cannot reach its database right now. Try again shortly.");
            return;
        }
        if (result instanceof SessionResult.Valid(AuthenticatedSession session)) {
            request.setAttribute(CurrentSession.ATTRIBUTE, session);
        }

        if (isPublic(method, path)) {
            // Signing out needs the CSRF token too while the session is valid, so no other site can do it.
            if (unsafe && !"POST".equals(method) && result instanceof SessionResult.Valid(AuthenticatedSession session)
                    && !csrfMatches(session, request.getHeader(CSRF_HEADER))) {
                Problems.write(request, response, IdentityErrors.CSRF_TOKEN_INVALID,
                        "The " + CSRF_HEADER + " header is missing or does not match the session.");
                return;
            }
            chain.doFilter(request, response);
            return;
        }
        if (result instanceof SessionResult.Invalid(SessionLookup reason)) {
            if (reason == SessionLookup.EXPIRED) {
                response.addHeader(HttpHeaders.SET_COOKIE, SessionCookie.clear(request));
                Problems.write(request, response, IdentityErrors.SESSION_EXPIRED, "The session has ended. Sign in again.");
            } else {
                Problems.write(request, response, KernelErrors.UNAUTHENTICATED, "Sign in to continue.");
            }
            return;
        }
        AuthenticatedSession session = ((SessionResult.Valid) result).session();
        if (path.startsWith("/actuator") && !session.account().platformAdmin()) {
            Problems.write(request, response, KernelErrors.FORBIDDEN, "This needs a platform administrator.");
            return;
        }
        if (unsafe && !csrfMatches(session, request.getHeader(CSRF_HEADER))) {
            Problems.write(request, response, IdentityErrors.CSRF_TOKEN_INVALID,
                    "The " + CSRF_HEADER + " header is missing or does not match the session.");
            return;
        }
        chain.doFilter(request, response);
    }

    /** Endpoints that need no session: signing in and out, and public metadata. */
    private static boolean isPublic(String method, String path) {
        return switch (path) {
            case "/api/v2/session" -> "POST".equals(method) || "DELETE".equals(method);
            case "/api/v2/version", "/api/v2/openapi.json", "/actuator/health", "/actuator/health/liveness",
                    "/actuator/health/readiness" -> "GET".equals(method);
            default -> false;
        };
    }

    private static boolean csrfMatches(AuthenticatedSession session, String header) {
        if (header == null) {
            return false;
        }
        return MessageDigest.isEqual(session.csrfToken().getBytes(StandardCharsets.UTF_8),
                header.getBytes(StandardCharsets.UTF_8));
    }

    private static String path(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String context = request.getContextPath();
        return context != null && !context.isEmpty() && uri.startsWith(context) ? uri.substring(context.length()) : uri;
    }
}
