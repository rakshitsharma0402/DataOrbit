package io.github.rakshitsharma0402.dataorbit.ingestion;

import java.io.InputStream;

import io.github.rakshitsharma0402.dataorbit.status.DatasetNotFoundException;
import io.github.rakshitsharma0402.dataorbit.status.UploadConflictException;

/**
 * Initialize and Upload, the first two public phases (handbook chapter 07). Execute belongs to
 * Workflow.
 */
public interface IngestionService {

    /**
     * Reserves a new dataset identity in INITIALIZED with its untrusted metadata.
     *
     * @throws UploadTooLargeException if the declared size exceeds the upload maximum; nothing is
     *     recorded then
     */
    UploadInitializationResult initialize(UploadInitializationRequest request);

    /**
     * Claims the dataset for a new attempt, streams the content into staging (counting and hashing
     * as bytes arrive) and commits STAGED. Returns only after that commit. No database transaction
     * is open while bytes are streamed. The caller owns and closes {@code content}.
     *
     * @throws DatasetNotFoundException if the dataset does not exist
     * @throws UploadConflictException if the dataset is not INITIALIZED or another attempt holds it
     * @throws UploadTooLargeException if the streamed bytes exceed the maximum; the claim is released
     * @throws UploadIncompleteException if streaming failed and nothing of the attempt remains; the
     *     claim is released
     * @throws UploadRecoveryRequiredException if the outcome is uncertain; evidence is kept
     */
    UploadResult upload(UploadRequest request, InputStream content);
}
