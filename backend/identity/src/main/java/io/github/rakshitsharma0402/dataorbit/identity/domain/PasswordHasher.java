package io.github.rakshitsharma0402.dataorbit.identity.domain;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.spec.KeySpec;
import java.util.Base64;
import java.util.Optional;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * Adaptive password hashing with PBKDF2-HMAC-SHA256 from the JDK (book section 6.2). The stored form
 * carries its parameters, {@code pbkdf2-sha256$<iterations>$<salt>$<hash>}, so the iteration count
 * can be raised later without breaking existing hashes; {@link #needsRehash} reports old ones.
 */
public final class PasswordHasher {

    private static final String PREFIX = "pbkdf2-sha256";
    private static final String ALGORITHM = "PBKDF2WithHmacSHA256";
    private static final int SALT_BYTES = 16;
    private static final int HASH_BITS = 256;
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private final int iterations;
    private final SecureRandom random;
    private final String dummyHash;

    public PasswordHasher(int iterations, SecureRandom random) {
        if (iterations < 1) {
            throw new IllegalArgumentException("iterations must be positive");
        }
        this.iterations = iterations;
        this.random = random;
        this.dummyHash = hash("not a password of any account");
    }

    /** A new salted hash of the password. */
    public String hash(String password) {
        byte[] salt = new byte[SALT_BYTES];
        random.nextBytes(salt);
        return PREFIX + "$" + iterations + "$" + ENCODER.encodeToString(salt) + "$"
                + ENCODER.encodeToString(derive(password, salt, iterations));
    }

    /** Whether the password matches the stored hash. A malformed stored value never matches. */
    public boolean matches(String password, String stored) {
        Optional<Parsed> parsed = parse(stored);
        if (parsed.isEmpty()) {
            return false;
        }
        byte[] actual = derive(password, parsed.get().salt(), parsed.get().iterations());
        return MessageDigest.isEqual(actual, parsed.get().hash());
    }

    /**
     * Spends the time of one verification without a stored hash, so that an unknown username takes
     * as long to refuse as a wrong password.
     */
    public void matchNothing(String password) {
        matches(password, dummyHash);
    }

    /** Whether the stored hash uses fewer iterations than new hashes. */
    public boolean needsRehash(String stored) {
        return parse(stored).map(parsed -> parsed.iterations() < iterations).orElse(true);
    }

    private static byte[] derive(String password, byte[] salt, int iterations) {
        char[] chars = password.toCharArray();
        try {
            KeySpec spec = new PBEKeySpec(chars, salt, iterations, HASH_BITS);
            return SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("PBKDF2 is not available", e);
        } finally {
            java.util.Arrays.fill(chars, '\0');
        }
    }

    private static Optional<Parsed> parse(String stored) {
        if (stored == null) {
            return Optional.empty();
        }
        String[] parts = stored.split("\\$");
        if (parts.length != 4 || !PREFIX.equals(parts[0])) {
            return Optional.empty();
        }
        try {
            int iterations = Integer.parseInt(parts[1]);
            byte[] salt = DECODER.decode(parts[2].getBytes(StandardCharsets.US_ASCII));
            byte[] hash = DECODER.decode(parts[3].getBytes(StandardCharsets.US_ASCII));
            if (iterations < 1 || salt.length == 0 || hash.length * 8 != HASH_BITS) {
                return Optional.empty();
            }
            return Optional.of(new Parsed(iterations, salt, hash));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private record Parsed(int iterations, byte[] salt, byte[] hash) {
    }
}
