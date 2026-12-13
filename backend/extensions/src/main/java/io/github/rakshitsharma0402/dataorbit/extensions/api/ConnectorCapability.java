package io.github.rakshitsharma0402.dataorbit.extensions.api;

/** What a connector can do, discoverable through {@code /api/v2/connectors} (book 4.13). */
public enum ConnectorCapability {
    /** The client pushes the bytes in the request body; the connector does not fetch them. */
    PUSHED_CONTENT,
    /** The client may send the SHA-256 it computed; a mismatch rejects the bytes. */
    CLIENT_CHECKSUM,
    /** The client declares the size before sending the bytes, checked against the upload limit. */
    DECLARED_SIZE,
    /** The format can be detected from the file name and suggested from the first bytes. */
    FORMAT_DETECTION
}
