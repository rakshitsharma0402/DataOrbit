package io.github.rakshitsharma0402.dataorbit.ingestion;

/** An upload is larger than the upload maximum. Nothing was recorded or stored for it. */
public final class UploadTooLargeException extends RuntimeException {

    private final long maxBytes;

    public UploadTooLargeException(long maxBytes) {
        super("the upload exceeds the maximum of " + maxBytes + " bytes");
        this.maxBytes = maxBytes;
    }

    /** The upload maximum that was exceeded. */
    public long maxBytes() {
        return maxBytes;
    }
}
