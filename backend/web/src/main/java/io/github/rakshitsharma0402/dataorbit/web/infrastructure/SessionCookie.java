package io.github.rakshitsharma0402.dataorbit.web.infrastructure;

import java.time.Duration;
import java.util.Optional;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.ResponseCookie;

/**
 * The session cookie (specification 05, section 3): {@code HttpOnly}, {@code SameSite=Strict},
 * {@code Secure} whenever the request arrived over TLS (directly or through the TLS proxy), and
 * limited to {@code /api}. It holds only the random session token.
 */
public final class SessionCookie {

    public static final String NAME = "DATAORBIT_SESSION";

    private SessionCookie() {
    }

    /** The session token of the request, if it has the cookie. */
    public static Optional<String> token(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return Optional.empty();
        }
        for (Cookie cookie : cookies) {
            if (NAME.equals(cookie.getName())) {
                return Optional.ofNullable(cookie.getValue());
            }
        }
        return Optional.empty();
    }

    /** The {@code Set-Cookie} value that stores a new session token. */
    public static String issue(HttpServletRequest request, String token, Duration maxAge) {
        return ResponseCookie.from(NAME, token).httpOnly(true).secure(request.isSecure()).sameSite("Strict")
                .path("/api").maxAge(maxAge).build().toString();
    }

    /** The {@code Set-Cookie} value that removes the cookie. */
    public static String clear(HttpServletRequest request) {
        return ResponseCookie.from(NAME, "").httpOnly(true).secure(request.isSecure()).sameSite("Strict")
                .path("/api").maxAge(Duration.ZERO).build().toString();
    }
}
