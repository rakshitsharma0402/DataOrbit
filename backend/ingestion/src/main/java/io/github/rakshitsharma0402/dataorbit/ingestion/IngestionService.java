package io.github.rakshitsharma0402.dataorbit.ingestion;

/**
 * Initialize and Upload, the first two public phases (handbook chapter 07). Execute belongs to
 * Workflow. The streaming upload is added in #40.
 */
public interface IngestionService {

    /**
     * Reserves a new dataset identity in INITIALIZED with its untrusted metadata.
     *
     * @throws UploadTooLargeException if the declared size exceeds the upload maximum; nothing is
     *     recorded then
     */
    UploadInitializationResult initialize(UploadInitializationRequest request);
}
