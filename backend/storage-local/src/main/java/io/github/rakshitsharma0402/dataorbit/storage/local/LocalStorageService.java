package io.github.rakshitsharma0402.dataorbit.storage.local;

import io.github.rakshitsharma0402.dataorbit.storage.api.CleanupResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectInspectionRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectWriteRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectWriteResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedRemovalRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectCondition;
import io.github.rakshitsharma0402.dataorbit.storage.api.ObjectEvidence;
import io.github.rakshitsharma0402.dataorbit.storage.api.QuarantineRemovalRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.QuarantineRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.QuarantineResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingCleanupRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StagingResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageException;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageFailure;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageInspection;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageInspectionRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReadResult;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageTier;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedTransferRequest;
import io.github.rakshitsharma0402.dataorbit.storage.api.VerifiedTransferResult;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * The local storage adapter: objects are files beneath one local storage root (handbook chapter 10,
 * ADR-0018). V1 keys and v2 workspace keys live side by side under the same root.
 *
 * <p>The root is supplied by the application at construction; this module never reads
 * configuration. Every key-to-path conversion goes through {@link ObjectPaths}.
 */
public final class LocalStorageService implements StorageService {

    /** Bytes read from a source and written to disk per step. Memory use does not grow with file size. */
    static final int BUFFER_BYTES = LocalFiles.BUFFER_BYTES;

    static final String PART_SUFFIX = LocalFiles.PART_SUFFIX;

    private final ObjectPaths paths;
    private final VerifiedCopy verifiedCopy;

    /**
     * @param storageRoot absolute path to an existing directory that this backend alone owns
     * @throws IllegalArgumentException if the root is relative or not an existing directory
     * @throws IOException if the root cannot be resolved
     */
    public LocalStorageService(Path storageRoot) throws IOException {
        this(storageRoot, CopyFaults.NONE);
    }

    /** For failure-injection tests only. */
    LocalStorageService(Path storageRoot, CopyFaults faults) throws IOException {
        this.paths = new ObjectPaths(storageRoot);
        this.verifiedCopy = new VerifiedCopy(paths, faults);
    }

    private static final String FINAL_STAGING_EXISTS = "a finalized object for this upload attempt already exists";

    /** The finalized staging key for an upload attempt (ADR-0003). Built from identifiers only. */
    static String stagedKey(UUID datasetId, UUID uploadAttemptId) {
        return "staging/" + datasetId + "/" + uploadAttemptId + ".csv";
    }

    /**
     * {@inheritDoc}
     *
     * <p>Writes {@code staging/{datasetId}/{attemptId}.csv.part} (created new, never reused), copies
     * the source in {@value #BUFFER_BYTES}-byte steps while counting bytes and computing SHA-256, stops
     * reading as soon as the cap is exceeded, forces the bytes to disk, then renames the file to its
     * final name. A final name therefore always means a complete write. If anything fails, the
     * {@code .part} file this call created is removed; nothing else is ever deleted.
     *
     * @throws StorageException {@link StorageFailure#SIZE_LIMIT_EXCEEDED} if the source holds more than
     *     {@code maximumAllowedBytes}; {@link StorageFailure#OBJECT_ALREADY_EXISTS} if this attempt's
     *     temporary or final object already exists (it is left untouched); {@link
     *     StorageFailure#OBJECT_KEY_REJECTED} if the staging location is unsafe
     */
    @Override
    public StagingResult stage(StagingRequest request, InputStream source) throws IOException {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(source, "source");

        String key = stagedKey(request.datasetId(), request.uploadAttemptId());
        Written written = writeNew(
                key,
                source,
                request.maximumAllowedBytes(),
                FINAL_STAGING_EXISTS,
                "a temporary object for this upload attempt already exists");
        return new StagingResult(
                request.datasetId(),
                written.reference(),
                SafeFilenames.sanitize(request.originalFilename()),
                written.sizeBytes(),
                written.sha256());
    }

    private record Written(StorageReference reference, long sizeBytes, String sha256) {}

    /**
     * Writes {@code key + ".part"} (created new, never reused), copies the source while counting bytes
     * and computing SHA-256, stops as soon as the cap is exceeded, forces the bytes to disk, then
     * renames the file to {@code key}. If anything fails, only the {@code .part} file this call created
     * is removed.
     */
    private Written writeNew(String key, InputStream source, long cap, String finalExists, String partExists)
            throws IOException {
        StorageReference finalReference = ObjectPaths.reference(key);
        Path part = paths.resolveForWrite(ObjectPaths.reference(key + PART_SUFFIX));
        Path target = paths.resolveExisting(finalReference);
        LocalFiles.requireAbsent(target, finalExists);

        FileChannel channel;
        try {
            channel = FileChannel.open(
                    part, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
        } catch (FileAlreadyExistsException e) {
            throw new StorageException(StorageFailure.OBJECT_ALREADY_EXISTS, partExists, e);
        }

        // From here on, the .part file exists because this call created it, so it is safe to remove.
        try {
            MessageDigest digest = LocalFiles.sha256();
            long sizeBytes;
            try (channel) {
                sizeBytes = copy(source, channel, digest, cap);
                channel.force(true);
            }
            LocalFiles.requireAbsent(target, finalExists);
            Files.move(part, target, StandardCopyOption.ATOMIC_MOVE);
            return new Written(finalReference, sizeBytes, LocalFiles.hex(digest));
        } catch (Throwable failure) {
            LocalFiles.removeOwnTemporary(part, failure);
            throw failure;
        }
    }

    /**
     * Copies at most {@code cap + 1} bytes, so an oversized source is detected without reading the
     * rest of it.
     */
    private static long copy(InputStream source, FileChannel channel, MessageDigest digest, long cap)
            throws IOException {
        byte[] buffer = new byte[BUFFER_BYTES];
        ByteBuffer wrapper = ByteBuffer.wrap(buffer);
        long total = 0;
        while (true) {
            long remaining = cap - total;
            int toRead = remaining >= buffer.length ? buffer.length : (int) remaining + 1;
            int read = source.read(buffer, 0, toRead);
            if (read == -1) {
                return total;
            }
            total += read;
            if (total > cap) {
                throw new StorageException(
                        StorageFailure.SIZE_LIMIT_EXCEEDED, "content is larger than the maximum allowed size");
            }
            digest.update(buffer, 0, read);
            wrapper.clear().limit(read);
            while (wrapper.hasRemaining()) {
                channel.write(wrapper);
            }
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>Opens finalized objects only; a {@code .part} key is refused. The size comes from the same
     * open file the bytes are read from. The stream is not buffered: read it in chunks. A failure while
     * reading is reported as {@link StorageFailure#READ_FAILED}, never as something about the content.
     * The checksum is not re-verified here; transfer verifies it.
     *
     * @throws StorageException {@link StorageFailure#OBJECT_NOT_FOUND} if no regular file exists for the
     *     reference; {@link StorageFailure#OBJECT_KEY_REJECTED} for a temporary object, another
     *     provider, or a path through or to a symbolic link
     */
    @Override
    public StorageReadResult open(StorageReadRequest request) throws IOException {
        Objects.requireNonNull(request, "request");
        StorageReference reference = request.reference();
        Path path = paths.resolveExisting(reference);
        String key = reference.objectKey();
        if (key.endsWith(PART_SUFFIX)) {
            throw new StorageException(StorageFailure.OBJECT_KEY_REJECTED, "temporary objects cannot be opened");
        }
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw notFound(null);
        }

        FileChannel channel;
        try {
            channel = FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException e) {
            throw notFound(e);
        }
        // Until the result is returned, this method owns the channel and must close it on failure.
        try {
            long sizeBytes = channel.size();
            String filename = key.substring(key.lastIndexOf('/') + 1);
            return new StorageReadResult(new ReadFailureStream(Channels.newInputStream(channel)), sizeBytes, filename);
        } catch (Throwable failure) {
            try {
                channel.close();
            } catch (IOException e) {
                failure.addSuppressed(e);
            }
            throw failure;
        }
    }

    private static StorageException notFound(Throwable cause) {
        return new StorageException(StorageFailure.OBJECT_NOT_FOUND, "no object exists for this reference", cause);
    }

    /**
     * {@inheritDoc}
     *
     * <p>The source must be a finalized staging object of the request's own dataset. The destination
     * is {@code {tier}/{datasetId}/{datasetId}.csv}; see {@link VerifiedCopy#copy} for the copy,
     * verification and existing-destination rules. The source is never modified or removed.
     *
     * @throws StorageException {@link StorageFailure#CHECKSUM_MISMATCH} if the source or the copy does
     *     not match {@code expectedSha256}; {@link StorageFailure#OBJECT_ALREADY_EXISTS} if a different
     *     or interrupted destination exists; {@link StorageFailure#OBJECT_NOT_FOUND} if the source is
     *     missing; {@link StorageFailure#OBJECT_KEY_REJECTED} if the source is not this dataset's
     *     finalized staging object or a path is unsafe
     */
    @Override
    public VerifiedTransferResult transfer(VerifiedTransferRequest request) throws IOException {
        Objects.requireNonNull(request, "request");
        Path source = stagedSource(request.datasetId(), request.sourceReference());
        StorageReference destination =
                ObjectPaths.reference(retainedKey(request.destinationTier(), request.datasetId()));
        VerifiedCopy.Verified copy = verifiedCopy.copy(source, destination, request.expectedSha256());
        return new VerifiedTransferResult(copy.destination(), request.destinationTier(), copy.sizeBytes(), copy.sha256());
    }

    /** The retained key for a dataset in a tier. Built from the dataset ID only. */
    static String retainedKey(StorageTier tier, UUID datasetId) {
        return tier.name().toLowerCase(Locale.ROOT) + "/" + datasetId + "/" + datasetId + ".csv";
    }

    /**
     * Resolves a copy source and checks that it is a finalized staging object of {@code datasetId}, so
     * a mismatched identity can never copy another dataset's file.
     */
    private Path stagedSource(UUID datasetId, StorageReference source) throws IOException {
        Path path = paths.resolveExisting(source);
        if (!isFinalizedStagingKey(datasetId, source.objectKey())) {
            throw new StorageException(
                    StorageFailure.OBJECT_KEY_REJECTED, "source must be a finalized staging object of the same dataset");
        }
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new StorageException(StorageFailure.OBJECT_NOT_FOUND, "no object exists for the source reference");
        }
        return path;
    }

    /**
     * {@inheritDoc}
     *
     * <p>Same source rules and verified copy as {@link #transfer}; the destination is {@code
     * quarantine/{datasetId}/{datasetId}.csv}. The staged source is never modified or removed.
     *
     * @throws StorageException with the same reasons as {@link #transfer}
     */
    @Override
    public QuarantineResult quarantine(QuarantineRequest request) throws IOException {
        Objects.requireNonNull(request, "request");
        Path source = stagedSource(request.datasetId(), request.sourceReference());
        StorageReference destination = ObjectPaths.reference(quarantineKey(request.datasetId()));
        VerifiedCopy.Verified copy = verifiedCopy.copy(source, destination, request.expectedSha256());
        return new QuarantineResult(copy.destination(), copy.sizeBytes(), copy.sha256());
    }

    /** The quarantine key for a dataset. Built from the dataset ID only. */
    static String quarantineKey(UUID datasetId) {
        return "quarantine/" + datasetId + "/" + datasetId + ".csv";
    }

    /** Whether {@code key} names a finalized object directly under {@code staging/{datasetId}/}. */
    private static boolean isFinalizedStagingKey(UUID datasetId, String key) {
        String prefix = "staging/" + datasetId + "/";
        return key.startsWith(prefix) && key.indexOf('/', prefix.length()) < 0 && !key.endsWith(PART_SUFFIX);
    }

    /** The keys a dataset's retained copy can have: one per tier, plus quarantine. */
    private static Set<String> retainedKeys(UUID datasetId) {
        Set<String> keys = new HashSet<>();
        for (StorageTier tier : StorageTier.values()) {
            keys.add(retainedKey(tier, datasetId));
        }
        keys.add(quarantineKey(datasetId));
        return keys;
    }

    /**
     * {@inheritDoc}
     *
     * <p>The retained copy is verified first, on every call: it must be this dataset's tier or
     * quarantine object and have {@code expectedSha256}. Only then is the staged object considered:
     * absent is {@link CleanupResult#ALREADY_ABSENT}; present with the same SHA-256 is removed. Anything
     * else is refused and every object is left in place.
     *
     * @throws StorageException {@link StorageFailure#OBJECT_KEY_REJECTED} if either reference is not
     *     this dataset's (finalized staging object, or tier or quarantine object); {@link
     *     StorageFailure#OBJECT_NOT_FOUND} if the retained copy is missing; {@link
     *     StorageFailure#CHECKSUM_MISMATCH} if the retained copy or the staged object does not match
     *     {@code expectedSha256}
     */
    @Override
    public CleanupResult cleanupStaging(StagingCleanupRequest request) throws IOException {
        Objects.requireNonNull(request, "request");
        UUID datasetId = request.datasetId();
        if (!isFinalizedStagingKey(datasetId, request.stagedReference().objectKey())) {
            throw new StorageException(
                    StorageFailure.OBJECT_KEY_REJECTED, "staged reference is not a finalized staging object of this dataset");
        }
        if (!retainedKeys(datasetId).contains(request.retainedReference().objectKey())) {
            throw new StorageException(
                    StorageFailure.OBJECT_KEY_REJECTED, "retained reference is not a retained object of this dataset");
        }
        Path staged = paths.resolveExisting(request.stagedReference());
        Path retained = paths.resolveExisting(request.retainedReference());

        if (!Files.isRegularFile(retained, LinkOption.NOFOLLOW_LINKS)) {
            throw new StorageException(
                    StorageFailure.OBJECT_NOT_FOUND, "retained copy not found; the staged object is kept");
        }
        if (!LocalFiles.measure(retained).sha256().equals(request.expectedSha256())) {
            throw new StorageException(
                    StorageFailure.CHECKSUM_MISMATCH,
                    "retained copy does not match the expected checksum; the staged object is kept");
        }
        return removeIfMatching(staged, request.expectedSha256());
    }

    /**
     * Removes {@code target} only if it is a regular file with {@code expectedSha256}. An absent target
     * is {@link CleanupResult#ALREADY_ABSENT}; anything else is refused and left in place.
     */
    private static CleanupResult removeIfMatching(Path target, String expectedSha256) throws IOException {
        if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            return CleanupResult.ALREADY_ABSENT;
        }
        if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
            throw new StorageException(StorageFailure.OBJECT_KEY_REJECTED, "object to remove is not a regular file");
        }
        if (!LocalFiles.measure(target).sha256().equals(expectedSha256)) {
            throw new StorageException(
                    StorageFailure.CHECKSUM_MISMATCH, "object does not match the authorized checksum; it is kept");
        }
        try {
            Files.delete(target);
        } catch (NoSuchFileException e) {
            return CleanupResult.ALREADY_ABSENT;
        }
        return CleanupResult.REMOVED;
    }

    /**
     * {@inheritDoc}
     *
     * <p>The reference must be exactly this dataset's quarantine object. It is removed only if it is a
     * regular file with {@code expectedSha256}; absent is {@link CleanupResult#ALREADY_ABSENT}. Expiry
     * eligibility is decided by the caller before this request is made.
     *
     * @throws StorageException {@link StorageFailure#OBJECT_KEY_REJECTED} if the reference is not this
     *     dataset's quarantine object or is a symbolic link; {@link StorageFailure#CHECKSUM_MISMATCH} if
     *     the object does not match {@code expectedSha256} (it is kept)
     */
    @Override
    public CleanupResult removeQuarantinedObject(QuarantineRemovalRequest request) throws IOException {
        Objects.requireNonNull(request, "request");
        if (!quarantineKey(request.datasetId()).equals(request.quarantineReference().objectKey())) {
            throw new StorageException(
                    StorageFailure.OBJECT_KEY_REJECTED, "reference is not this dataset's quarantine object");
        }
        Path target = paths.resolveExisting(request.quarantineReference());
        return removeIfMatching(target, request.expectedSha256());
    }

    /** The areas a dataset can have objects in, each as {@code {area}/{datasetId}/}. */
    private static final List<String> AREAS = List.of("staging", "hot", "warm", "cold", "quarantine");

    /**
     * {@inheritDoc}
     *
     * <p>Lists {@code {area}/{datasetId}/} in every area without creating anything, following no link
     * and changing nothing, and merges what it finds with the expected objects. Per object: a {@code
     * .part} file is TEMPORARY; a readable regular file is FINALIZED; a file that cannot be read in full,
     * a symbolic link (never followed) or anything that is not a regular file is UNREADABLE; an expected
     * object that is absent is MISSING. Size and SHA-256 are reported when they could be measured, and
     * the upload attempt is parsed from staging names (ADR-0003). Results are sorted by key.
     *
     * @throws StorageException {@link StorageFailure#OBJECT_KEY_REJECTED} if an expected object is not
     *     one of this dataset's, if a dataset directory is a symbolic link or not a directory, or if a
     *     found name cannot be expressed as an object key
     * @throws IOException if a dataset directory cannot be listed
     */
    @Override
    public StorageInspection inspect(StorageInspectionRequest request) throws IOException {
        Objects.requireNonNull(request, "request");
        UUID datasetId = request.datasetId();
        for (StorageReference expected : request.expectedObjects()) {
            if (!belongsToDataset(datasetId, expected)) {
                throw new StorageException(
                        StorageFailure.OBJECT_KEY_REJECTED, "an expected object is not one of this dataset's objects");
            }
        }

        Map<String, ObjectEvidence> evidence = new TreeMap<>();
        for (String area : AREAS) {
            String directoryKey = area + "/" + datasetId;
            Path directory = paths.resolveExisting(ObjectPaths.reference(directoryKey));
            if (!Files.exists(directory, LinkOption.NOFOLLOW_LINKS)) {
                continue;
            }
            if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
                throw new StorageException(
                        StorageFailure.OBJECT_KEY_REJECTED, "a dataset directory is not a directory");
            }
            try (DirectoryStream<Path> entries = Files.newDirectoryStream(directory)) {
                for (Path entry : entries) {
                    StorageReference reference = foundReference(directoryKey, entry.getFileName().toString());
                    evidence.put(reference.objectKey(), observe(entry, reference));
                }
            }
        }
        for (StorageReference expected : request.expectedObjects()) {
            evidence.computeIfAbsent(
                    expected.objectKey(),
                    key -> new ObjectEvidence(expected, ObjectCondition.MISSING, null, null, attemptOf(key)));
        }
        return new StorageInspection(datasetId, List.copyOf(evidence.values()));
    }

    /** Whether {@code reference} names an object directly under one of this dataset's directories. */
    private static boolean belongsToDataset(UUID datasetId, StorageReference reference) {
        if (!ObjectPaths.PROVIDER.equals(reference.provider())) {
            return false;
        }
        String key = reference.objectKey();
        for (String area : AREAS) {
            String prefix = area + "/" + datasetId + "/";
            if (key.startsWith(prefix) && key.indexOf('/', prefix.length()) < 0) {
                return true;
            }
        }
        return false;
    }

    private static StorageReference foundReference(String directoryKey, String name) throws StorageException {
        try {
            return ObjectPaths.reference(directoryKey + "/" + name);
        } catch (IllegalArgumentException e) {
            throw new StorageException(
                    StorageFailure.OBJECT_KEY_REJECTED, "a stored name cannot be expressed as an object key", e);
        }
    }

    /** Observes one directory entry without following links or changing anything. */
    private static ObjectEvidence observe(Path entry, StorageReference reference) {
        UUID attempt = attemptOf(reference.objectKey());
        if (Files.isSymbolicLink(entry) || !Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)) {
            return new ObjectEvidence(reference, ObjectCondition.UNREADABLE, null, null, attempt);
        }
        Long size = null;
        try {
            size = Files.size(entry);
            LocalFiles.Measured measured = LocalFiles.measure(entry);
            ObjectCondition condition = reference.objectKey().endsWith(PART_SUFFIX)
                    ? ObjectCondition.TEMPORARY
                    : ObjectCondition.FINALIZED;
            return new ObjectEvidence(reference, condition, measured.sizeBytes(), measured.sha256(), attempt);
        } catch (NoSuchFileException e) {
            return new ObjectEvidence(reference, ObjectCondition.MISSING, null, null, attempt);
        } catch (IOException e) {
            return new ObjectEvidence(reference, ObjectCondition.UNREADABLE, size, null, attempt);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>The key is {@code workspaces/<workspaceId>/assets/<assetId>/versions/<versionId>/content} for
     * a version and {@code workspaces/<workspaceId>/jobs/<jobId>/<attemptId>/<artifactName>} for an
     * artifact. The write protocol is the one of {@link #stage}: a new {@code .part} file, counted
     * bytes, SHA-256 while streaming, forced to disk, then a rename that never overwrites.
     *
     * @throws StorageException {@link StorageFailure#SIZE_LIMIT_EXCEEDED} if the source holds more than
     *     {@code maximumAllowedBytes}; {@link StorageFailure#OBJECT_ALREADY_EXISTS} if the object or its
     *     temporary object already exists (left untouched); {@link StorageFailure#OBJECT_KEY_REJECTED} if
     *     the location is unsafe
     */
    @Override
    public ObjectWriteResult write(ObjectWriteRequest request, InputStream source) throws IOException {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(source, "source");
        Written written = writeNew(
                WorkspaceKeys.keyOf(request.target()),
                source,
                request.maximumAllowedBytes(),
                "an object already exists for this target",
                "a temporary object for this target already exists");
        return new ObjectWriteResult(written.reference(), written.sizeBytes(), written.sha256());
    }

    /**
     * {@inheritDoc}
     *
     * <p>Accepts finalized workspace objects and V1 objects in {@code hot/}, {@code warm/}, {@code cold/}
     * and {@code quarantine/}. The object is read in full first; it is removed only if it is a regular
     * file whose size and SHA-256 both match. An absent object is {@link CleanupResult#ALREADY_ABSENT}.
     *
     * @throws StorageException {@link StorageFailure#OBJECT_KEY_REJECTED} for another provider, a V1
     *     staging or temporary object, a symbolic link, something that is not a regular file, or an
     *     unsafe path; {@link StorageFailure#CHECKSUM_MISMATCH} if size or SHA-256 differ (the object is
     *     kept)
     */
    @Override
    public CleanupResult remove(VerifiedRemovalRequest request) throws IOException {
        Objects.requireNonNull(request, "request");
        StorageReference reference = request.reference();
        if (!WorkspaceKeys.isRemovable(reference.objectKey())) {
            throw new StorageException(
                    StorageFailure.OBJECT_KEY_REJECTED,
                    "only finalized workspace objects and V1 retained objects can be removed this way");
        }
        Path target = paths.resolveExisting(reference);
        if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            return CleanupResult.ALREADY_ABSENT;
        }
        if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
            throw new StorageException(StorageFailure.OBJECT_KEY_REJECTED, "object to remove is not a regular file");
        }
        LocalFiles.Measured measured = LocalFiles.measure(target);
        if (measured.sizeBytes() != request.expectedSizeBytes() || !measured.sha256().equals(request.expectedSha256())) {
            throw new StorageException(
                    StorageFailure.CHECKSUM_MISMATCH, "object does not match the authorized size and checksum; it is kept");
        }
        try {
            Files.delete(target);
        } catch (NoSuchFileException e) {
            return CleanupResult.ALREADY_ABSENT;
        }
        return CleanupResult.REMOVED;
    }

    /**
     * {@inheritDoc}
     *
     * <p>Works for any key in either layout, without following links or creating anything. A {@code
     * .part} file is TEMPORARY, a readable regular file FINALIZED, an absent object MISSING, and a
     * symbolic link, a non-regular file or a file that cannot be read in full UNREADABLE.
     *
     * @throws StorageException {@link StorageFailure#OBJECT_KEY_REJECTED} for another provider or a path
     *     through a symbolic link
     */
    @Override
    public ObjectEvidence inspectObject(ObjectInspectionRequest request) throws IOException {
        Objects.requireNonNull(request, "request");
        StorageReference reference = request.reference();
        // resolve(), not resolveExisting(): a symbolic link as the object itself is reported, not refused.
        Path target = paths.resolveForInspection(reference);
        if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            return new ObjectEvidence(reference, ObjectCondition.MISSING, null, null, attemptOf(reference.objectKey()));
        }
        return observe(target, reference);
    }

    /**
     * Parses the upload attempt from {@code staging/{datasetId}/{attemptId}.csv[.part]} (ADR-0003).
     * Returns {@code null} for any other key, including a name that is not exactly a UUID.
     */
    static UUID attemptOf(String key) {
        if (!key.startsWith("staging/")) {
            return null;
        }
        String name = key.substring(key.lastIndexOf('/') + 1);
        String withoutPart = name.endsWith(PART_SUFFIX) ? name.substring(0, name.length() - PART_SUFFIX.length()) : name;
        if (!withoutPart.endsWith(".csv")) {
            return null;
        }
        String candidate = withoutPart.substring(0, withoutPart.length() - ".csv".length());
        try {
            UUID attempt = UUID.fromString(candidate);
            return attempt.toString().equals(candidate) ? attempt : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
