package io.github.rakshitsharma0402.dataorbit.ingestion;

import java.util.UUID;

/** An upload is larger than the upload maximum. Nothing was stored for it. */
public final class UploadTooLargeException extends RuntimeException {

    private final long maxBytes;
    private final UUID datasetId;

    /** The declared size at initialization is too large; no dataset exists. */
    public UploadTooLargeException(long maxBytes) {
        this(maxBytes, null);
    }

    /** The streamed bytes of this dataset's upload exceeded the maximum; the claim was released. */
    public UploadTooLargeException(long maxBytes, UUID datasetId) {
        super("the upload exceeds the maximum of " + maxBytes + " bytes");
        this.maxBytes = maxBytes;
        this.datasetId = datasetId;
    }

    /** The upload maximum that was exceeded. */
    public long maxBytes() {
        return maxBytes;
    }

    /** The dataset, or {@code null} when the declared size was refused at initialization. */
    public UUID datasetId() {
        return datasetId;
    }
}
