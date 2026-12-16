package io.github.rakshitsharma0402.dataorbit.ingestion.domain;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.InvalidRequestException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/** Pure rules of v2 ingestion. */
public final class IngestionRules {

    /** The longest original filename kept, in characters (V1 rule). */
    public static final int MAX_FILENAME = 1024;
    /** The longest asset name, in characters (catalog rule). */
    public static final int MAX_ASSET_NAME = 200;
    /** The name of a new asset when neither a name nor a usable file name is given. */
    public static final String DEFAULT_ASSET_NAME = "Ingested data";
    /** The artifact name of a quarantined file under its job attempt (ADR-0019). */
    public static final String QUARANTINE_ARTIFACT = "quarantine";

    private static final Pattern SHA256 = Pattern.compile("[0-9a-fA-F]{64}");

    private IngestionRules() {
    }

    /**
     * The ID a new asset is registered under: derived from the request, so the version's bytes can be
     * written under it before the asset exists, and recovery can find them (ADR-0019).
     */
    public static AssetId newAssetId(UUID requestId) {
        return new AssetId(UUID.nameUUIDFromBytes(("dataorbit-ingestion-asset:" + requestId).getBytes(StandardCharsets.UTF_8)));
    }

    /**
     * The original filename, checked; {@code null} stays {@code null}. Control characters (CR, LF, tab,
     * NUL and the rest) are refused: the name is shown in screens, lineage and audit records, and a line
     * break in it could forge a log line or a header.
     */
    public static String filename(String filename) {
        if (filename == null) {
            return null;
        }
        if (filename.codePointCount(0, filename.length()) > MAX_FILENAME) {
            throw InvalidRequestException.field("originalFilename", "TOO_LONG",
                    "originalFilename must have at most " + MAX_FILENAME + " characters.");
        }
        if (filename.chars().anyMatch(Character::isISOControl)) {
            throw InvalidRequestException.field("originalFilename", "INVALID",
                    "originalFilename must not contain control characters.");
        }
        return filename;
    }

    /** A new asset's name: the given name, else the file name without its extension, else a default. */
    public static String assetName(String declared, String filename) {
        if (declared != null) {
            String name = declared.strip();
            if (name.isEmpty()) {
                throw InvalidRequestException.field("targetAssetName", "REQUIRED", "targetAssetName must not be blank.");
            }
            if (name.codePointCount(0, name.length()) > MAX_ASSET_NAME) {
                throw InvalidRequestException.field("targetAssetName", "TOO_LONG",
                        "targetAssetName must have at most " + MAX_ASSET_NAME + " characters.");
            }
            if (name.chars().anyMatch(Character::isISOControl)) {
                throw InvalidRequestException.field("targetAssetName", "INVALID",
                        "targetAssetName must not contain control characters.");
            }
            return name;
        }
        if (filename == null) {
            return DEFAULT_ASSET_NAME;
        }
        String base = filename.substring(Math.max(filename.lastIndexOf('/'), filename.lastIndexOf('\\')) + 1);
        int dot = base.lastIndexOf('.');
        String stem = (dot > 0 ? base.substring(0, dot) : base).strip();
        StringBuilder safe = new StringBuilder();
        stem.codePoints().filter(c -> !Character.isISOControl(c)).limit(MAX_ASSET_NAME).forEach(safe::appendCodePoint);
        String name = safe.toString().strip();
        return name.isEmpty() ? DEFAULT_ASSET_NAME : name;
    }

    /**
     * The lineage label of an external source: {@code <connectorId>:<name>} with control characters
     * removed and the name cut to 500 characters, or the connector ID alone without a name. Metadata
     * only, never a path.
     */
    public static String sourceLabel(String connectorId, String originalName) {
        if (originalName == null || originalName.isBlank()) {
            return connectorId;
        }
        StringBuilder safe = new StringBuilder();
        originalName.codePoints().filter(c -> !Character.isISOControl(c)).limit(500).forEach(safe::appendCodePoint);
        return safe.isEmpty() ? connectorId : connectorId + ":" + safe;
    }

    /** A client SHA-256, lowercased; {@code null} stays {@code null}. */
    public static String expectedSha256(String sha256) {
        if (sha256 == null) {
            return null;
        }
        if (!SHA256.matcher(sha256).matches()) {
            throw InvalidRequestException.field("X-Content-SHA256", "INVALID",
                    "X-Content-SHA256 must be 64 hexadecimal characters.");
        }
        return sha256.toLowerCase(Locale.ROOT);
    }
}
