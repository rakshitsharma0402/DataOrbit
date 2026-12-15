package io.github.rakshitsharma0402.dataorbit.catalog.api;

import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

/**
 * An open download of an available version. The caller must close it.
 *
 * @param stream    the version's bytes
 * @param sizeBytes their number
 * @param sha256    their recorded SHA-256
 * @param filename  a safe attachment filename built from the asset name and version number
 */
public record VersionContent(InputStream stream, long sizeBytes, String sha256, String filename) implements AutoCloseable {

    public VersionContent {
        Objects.requireNonNull(stream, "stream");
        Objects.requireNonNull(sha256, "sha256");
        Objects.requireNonNull(filename, "filename");
    }

    /**
     * The safe file name a version is downloaded under: the asset name reduced to ASCII letters,
     * digits, {@code -}, {@code _} and {@code .}, then {@code -v<number>.<format>}.
     */
    public static String filename(String assetName, int versionNumber, String formatId) {
        return io.github.rakshitsharma0402.dataorbit.catalog.domain.CatalogRules.downloadFilename(assetName,
                versionNumber, formatId);
    }

    @Override
    public void close() throws IOException {
        stream.close();
    }
}
