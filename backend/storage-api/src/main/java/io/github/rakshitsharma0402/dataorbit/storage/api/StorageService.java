package io.github.rakshitsharma0402.dataorbit.storage.api;

import java.io.IOException;
import java.io.InputStream;

/**
 * The storage port: the seven V1 storage capabilities (handbook chapters 10 and 27) and the three
 * workspace-object operations of ADR-0018.
 *
 * <p>Callers identify objects only by {@link StorageReference}; an implementation (for V1, the local
 * adapter) decides where bytes physically live. No operation owns a PostgreSQL transaction. Every
 * operation streams: none buffers a whole file in memory.
 */
public interface StorageService {

    /**
     * Streams an upload attempt's bytes into an attempt-owned staging object, counting actual bytes
     * against the cap and computing SHA-256 as they arrive, then finalizes it without overwriting.
     *
     * @param request the dataset, attempt, untrusted filename and byte cap
     * @param source the upload bytes; read but not closed by this method
     * @return the finalized staging object with its actual size and checksum
     * @throws IOException if the bytes cannot be staged, including when the cap is exceeded
     */
    StagingResult stage(StagingRequest request, InputStream source) throws IOException;

    /**
     * Opens a stored object for streaming. The caller must close the result.
     *
     * @param request the trusted reference to read
     * @return an open read; closing it closes the stream
     * @throws IOException if the object is missing or cannot be opened
     */
    StorageReadResult open(StorageReadRequest request) throws IOException;

    /**
     * Copies a staged object into a retention tier and verifies size and checksum before
     * finalizing. The source is preserved whatever happens.
     *
     * @param request the source, destination tier and expected checksum
     * @return the verified destination
     * @throws IOException if the copy fails or cannot be verified; no verified destination exists then
     */
    VerifiedTransferResult transfer(VerifiedTransferRequest request) throws IOException;

    /**
     * Copies an invalid but accepted staged file into quarantine and verifies it before finalizing.
     * The source is preserved whatever happens.
     *
     * @param request the source and expected checksum
     * @return the verified quarantine copy
     * @throws IOException if the copy fails or cannot be verified
     */
    QuarantineResult quarantine(QuarantineRequest request) throws IOException;

    /**
     * Removes a staged source after its retained copy is durably committed, only when the request's
     * evidence matches what is stored.
     *
     * @param request the exact staged and retained objects and their checksum
     * @return {@link CleanupResult#REMOVED} or, for a repeated authorized request, {@link
     *     CleanupResult#ALREADY_ABSENT}
     * @throws IOException if removal is refused or fails; the object is then left in place
     */
    CleanupResult cleanupStaging(StagingCleanupRequest request) throws IOException;

    /**
     * Removes an expired quarantine object, only when its identity and checksum match.
     *
     * @param request the exact quarantine object and its checksum
     * @return {@link CleanupResult#REMOVED} or {@link CleanupResult#ALREADY_ABSENT}
     * @throws IOException if removal is refused or fails; the object is then left in place
     */
    CleanupResult removeQuarantinedObject(QuarantineRemovalRequest request) throws IOException;

    /**
     * Reports evidence about a dataset's objects, including unrecorded temporary objects. Never
     * deletes or changes anything.
     *
     * @param request the dataset and the objects the database expects
     * @return evidence for every expected or discovered object
     * @throws IOException if the dataset's objects cannot be listed at all
     */
    StorageInspection inspect(StorageInspectionRequest request) throws IOException;

    /**
     * Streams a new workspace object (an asset version or a job artifact), counting actual bytes
     * against the cap and computing SHA-256 as they arrive, then finalizes it without overwriting
     * (ADR-0018). The key is built from the target's identifiers only.
     *
     * @param request the target object and byte cap
     * @param source the bytes; read but not closed by this method
     * @return the finalized object with its actual size and checksum
     * @throws IOException if the bytes cannot be written, including when the cap is exceeded or the
     *     object already exists; no finalized object exists then
     */
    ObjectWriteResult write(ObjectWriteRequest request, InputStream source) throws IOException;

    /**
     * Removes one finalized workspace object or V1 retained object, only when its size and SHA-256
     * match the request (ADR-0018). The caller decides eligibility; Storage verifies evidence.
     *
     * @param request the exact object and the evidence it must match
     * @return {@link CleanupResult#REMOVED} or, when nothing exists for the reference, {@link
     *     CleanupResult#ALREADY_ABSENT}
     * @throws IOException if removal is refused or fails; the object is then left in place
     */
    CleanupResult remove(VerifiedRemovalRequest request) throws IOException;

    /**
     * Reports evidence about one object in either key layout (ADR-0018). Never deletes or changes
     * anything.
     *
     * @param request the object to inspect
     * @return what was observed, with size and SHA-256 when they could be measured
     * @throws IOException if the reference is refused (another provider, unsafe path)
     */
    ObjectEvidence inspectObject(ObjectInspectionRequest request) throws IOException;
}
