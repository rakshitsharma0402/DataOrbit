package io.github.rakshitsharma0402.dataorbit.identity.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * Session and CSRF tokens. The session token is 32 random bytes; only its SHA-256 is stored. The
 * CSRF token is derived from the session token, so the server can give it to the client again
 * without storing it; only its SHA-256 is stored, too.
 */
public final class SessionTokens {

    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

    private final SecureRandom random;

    public SessionTokens(SecureRandom random) {
        this.random = random;
    }

    /** A new random session token: 43 URL-safe characters. */
    public String newToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return ENCODER.encodeToString(bytes);
    }

    /** Whether the text has the shape of a session token (checked before any database lookup). */
    public static boolean wellFormed(String token) {
        return token != null && TOKEN.matcher(token).matches();
    }

    /** The CSRF token of a session token. */
    public static String csrfToken(String sessionToken) {
        return ENCODER.encodeToString(sha256(("csrf\0" + sessionToken).getBytes(StandardCharsets.UTF_8)));
    }

    /** Lower-case hex SHA-256 of the text: the stored form of tokens and client addresses. */
    public static String sha256Hex(String text) {
        return HexFormat.of().formatHex(sha256(text.getBytes(StandardCharsets.UTF_8)));
    }

    /** Constant-time comparison of two hex digests. */
    public static boolean digestsEqual(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.US_ASCII), b.getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
