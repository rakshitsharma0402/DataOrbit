package io.github.rakshitsharma0402.dataorbit.storage.api;

import java.util.Objects;

/** Constructor checks shared by the Storage API records. Messages name the field, never its value. */
final class Checks {

    /** Length of a SHA-256 digest written as hexadecimal: 32 bytes, two characters each. */
    static final int SHA256_HEX_LENGTH = 64;

    private Checks() {}

    /**
     * Requires a SHA-256 digest as exactly 64 lowercase hexadecimal characters, so that two
     * checksums of the same bytes always compare equal as strings.
     */
    static String requireSha256(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.length() != SHA256_HEX_LENGTH) {
            throw new IllegalArgumentException(name + " must be 64 lowercase hexadecimal characters");
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
            if (!hex) {
                throw new IllegalArgumentException(name + " must be 64 lowercase hexadecimal characters");
            }
        }
        return value;
    }

    static long requireNonNegative(long value, String name) {
        if (value < 0) {
            throw new IllegalArgumentException(name + " must not be negative");
        }
        return value;
    }

    static long requirePositive(long value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    static String requireNotBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
