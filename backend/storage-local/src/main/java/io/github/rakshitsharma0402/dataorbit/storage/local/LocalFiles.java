package io.github.rakshitsharma0402.dataorbit.storage.local;

import io.github.rakshitsharma0402.dataorbit.storage.api.StorageException;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageFailure;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** File helpers shared by the local adapter's operations. */
final class LocalFiles {

    /** Bytes read or written per step. Memory use does not grow with file size. */
    static final int BUFFER_BYTES = 64 * 1024;

    /** Suffix of an object that is still being written. */
    static final String PART_SUFFIX = ".part";

    /** Size and SHA-256 measured by reading a file. */
    record Measured(long sizeBytes, String sha256) {}

    private LocalFiles() {}

    static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("every Java runtime must provide SHA-256", e);
        }
    }

    static String hex(MessageDigest digest) {
        return HexFormat.of().formatHex(digest.digest());
    }

    /** Reads a file in full, without following a symbolic link, and returns its size and SHA-256. */
    static Measured measure(Path file) throws IOException {
        MessageDigest digest = sha256();
        long size = 0;
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            ByteBuffer buffer = ByteBuffer.allocate(BUFFER_BYTES);
            int read;
            while ((read = channel.read(buffer)) != -1) {
                digest.update(buffer.array(), 0, read);
                size += read;
                buffer.clear();
            }
        }
        return new Measured(size, hex(digest));
    }

    /**
     * Refuses to finalize onto an existing object. Java's atomic move may replace an existing file on
     * POSIX systems, so the check is explicit. Keys are built from fresh or dataset-owned identifiers
     * and one backend owns the root (ADR-0002), so nothing can appear between this check and the move.
     */
    static void requireAbsent(Path target, String message) throws StorageException {
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            throw new StorageException(StorageFailure.OBJECT_ALREADY_EXISTS, message);
        }
    }

    /**
     * Removes a {@code .part} file that the current call created itself. Nothing else is ever removed
     * on failure. If removal fails, the file stays for inspection to report as TEMPORARY.
     */
    static void removeOwnTemporary(Path part, Throwable failure) {
        try {
            Files.deleteIfExists(part);
        } catch (IOException e) {
            failure.addSuppressed(e);
        }
    }
}
