package io.github.rakshitsharma0402.dataorbit.catalog.api;

import java.util.Map;
import java.util.Objects;

/**
 * How to store uploaded bytes as a new version.
 *
 * @param formatId       {@code csv}, {@code json}, {@code jsonl} or {@code parquet}
 * @param formatOptions  the declared options (the CSV dialect); checked by the format provider
 * @param expectedSha256 the SHA-256 the client computed, or {@code null}; a mismatch rejects the upload
 */
public record VersionUpload(String formatId, Map<String, String> formatOptions, String expectedSha256) {

    public VersionUpload {
        Objects.requireNonNull(formatId, "formatId");
        formatOptions = formatOptions == null ? Map.of() : Map.copyOf(formatOptions);
    }
}
