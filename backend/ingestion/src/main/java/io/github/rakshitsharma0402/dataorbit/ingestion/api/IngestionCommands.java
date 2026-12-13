package io.github.rakshitsharma0402.dataorbit.ingestion.api;

import io.github.rakshitsharma0402.dataorbit.execution.api.JobView;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;

/** The three-phase ingestion of specification 02, section 2.5. Permission {@code ingestion.create}. */
public interface IngestionCommands {

    /**
     * Records a new request in one short transaction with {@code ingestion.request.initialized}. The
     * target, connector, format and declared size are checked first.
     */
    IngestionView initialize(WorkspaceContext context, NewIngestion request);

    /**
     * Streams the bytes through the request's connector into an attempt-owned staging object. Three
     * regions, never a transaction across the transfer: claim the attempt, stream with counted size and
     * SHA-256, then record {@code STAGED} with {@code ingestion.upload.staged}. A failure that provably
     * left nothing releases the claim; any other failure leaves {@code RECOVERY_REQUIRED}.
     *
     * @param expectedSha256 the SHA-256 the client computed, or {@code null}; a mismatch removes the
     *                       bytes again (verified) and releases the claim
     * @throws IOException if the bytes cannot be read from the client
     */
    IngestionView upload(WorkspaceContext context, UUID requestId, InputStream content, String expectedSha256)
            throws IOException;

    /**
     * Creates the ingestion job for staged bytes in one short transaction. A repeated submit while a job
     * is active answers {@code JOB_CONFLICT}; after a failed job it starts a new one.
     */
    JobView submit(WorkspaceContext context, UUID requestId);

    /**
     * Confirmed review action for an upload in {@code RECOVERY_REQUIRED}: re-checks the attempt's
     * staging object first. When it is missing, or finalized and readable in full, the bytes are removed
     * with exactly the measured size and SHA-256 and the request returns to {@code INITIALIZED} so the
     * client can upload again; any other evidence refuses the action and changes nothing. Records
     * {@code ingestion.upload.review-discarded}. Permission {@code job.review}.
     *
     * @throws IngestionException {@code UPLOAD_CONFLICT} if the upload does not need review, or
     *         {@code UPLOAD_RECOVERY_REQUIRED} if its evidence is still uncertain
     */
    IngestionView reviewDiscardUpload(WorkspaceContext context, UUID requestId);
}
