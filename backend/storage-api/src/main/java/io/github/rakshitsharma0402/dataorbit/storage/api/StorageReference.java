package io.github.rakshitsharma0402.dataorbit.storage.api;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Identifies one object held by a storage provider (handbook chapter 10).
 *
 * <p>A reference is a logical name, not a location on disk. Business code passes references around
 * and never sees a {@code java.nio.file.Path}; only the provider's adapter (for V1, {@code
 * storage-local}) turns an object key into a physical location, and that adapter performs the real
 * containment checks, including symlinks.
 *
 * <p>The constructor applies provider-neutral key rules as an extra layer of defence: a key is one or
 * more non-empty segments separated by {@code /}, with no {@code .} or {@code ..} segment, no leading
 * or trailing {@code /}, no backslash and no control characters. Every key DataOrbit generates
 * (ADR-0003) already has this shape. Exception messages never repeat the rejected key.
 *
 * @param provider the storage provider's identifier, such as {@code local}: a lowercase letter
 *     followed by lowercase letters, digits or hyphens
 * @param objectKey the provider-independent object key, such as {@code staging/{datasetId}/{attemptId}.csv}
 */
public record StorageReference(String provider, String objectKey) {

    private static final Pattern PROVIDER = Pattern.compile("[a-z][a-z0-9-]*");

    public StorageReference {
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(objectKey, "objectKey");
        if (!PROVIDER.matcher(provider).matches()) {
            throw new IllegalArgumentException(
                    "provider must be a lowercase letter followed by lowercase letters, digits or hyphens");
        }
        requireSafeKey(objectKey);
    }

    private static void requireSafeKey(String key) {
        if (key.isEmpty()) {
            throw new IllegalArgumentException("objectKey must not be empty");
        }
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            if (c == '\\') {
                throw new IllegalArgumentException("objectKey must not contain a backslash");
            }
            if (Character.isISOControl(c)) {
                throw new IllegalArgumentException("objectKey must not contain control characters");
            }
        }
        // limit -1 keeps trailing empty strings, so "a/" and "/a" both yield an empty segment.
        for (String segment : key.split("/", -1)) {
            if (segment.isEmpty()) {
                throw new IllegalArgumentException(
                        "objectKey must not start or end with '/' or contain an empty segment");
            }
            if (segment.equals(".") || segment.equals("..")) {
                throw new IllegalArgumentException("objectKey must not contain '.' or '..' segments");
            }
        }
    }
}
