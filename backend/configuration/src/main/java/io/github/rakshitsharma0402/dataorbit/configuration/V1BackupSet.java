package io.github.rakshitsharma0402.dataorbit.configuration;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileVisitOption;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * The backup set a V1 database must have before v2 migrates it (specification 07, section 5, step 5):
 * the directory {@code scripts/backup.sh} wrote, named by {@code dataorbit.migration.v1-backup}. Its
 * {@code SHA256SUMS} must match {@code database.dump}, {@code storage.tar} and {@code manifest.txt}, and
 * the manifest's Flyway version, datasets by disposition and file count must match the live database and
 * storage root, which proves the set was taken of exactly this installation after V1 last changed it.
 *
 * <p>Messages never echo paths or values, only which check failed.
 */
public final class V1BackupSet {

    /** The setting that names the backup set directory. */
    public static final String SETTING = "dataorbit.migration.v1-backup";

    static final List<String> FILES = List.of("database.dump", "storage.tar", "manifest.txt");

    private V1BackupSet() {
    }

    /**
     * What the live installation looks like, measured the way {@code scripts/backup.sh} measures it.
     *
     * @param flywayVersion         the highest successful Flyway version
     * @param datasetsByDisposition for example {@code QUARANTINED=1 STORED=4}, or {@code none}
     * @param filesInStorageRoot    regular files under the storage root, links not followed
     */
    public record LiveFacts(String flywayVersion, String datasetsByDisposition, long filesInStorageRoot) {
        public LiveFacts {
            Objects.requireNonNull(flywayVersion, "flywayVersion");
            Objects.requireNonNull(datasetsByDisposition, "datasetsByDisposition");
        }
    }

    /**
     * Checks the backup set against the live installation.
     *
     * @param backupDir the configured setting, or {@code null} when it is not set
     * @throws InvalidStartupSettingException naming {@link #SETTING} and the failed check
     */
    public static void verify(String backupDir, LiveFacts live) {
        Objects.requireNonNull(live, "live");
        if (backupDir == null || backupDir.isBlank()) {
            fail("must name the backup set of this V1 database, written by scripts/backup.sh after V1 was stopped;"
                    + " v2 migrates a V1 database only after a verified backup (docs/design/v2/07-v1-migration.md)");
        }
        Path dir = Path.of(backupDir);
        if (!dir.isAbsolute() || !Files.isDirectory(dir)) {
            fail("must be the absolute path of an existing backup set directory");
        }
        Map<String, String> sums = checksums(dir.resolve("SHA256SUMS"));
        for (String file : FILES) {
            String expected = sums.get(file);
            if (expected == null) {
                fail("SHA256SUMS of the backup set does not list " + file);
            }
            if (!expected.equalsIgnoreCase(sha256(dir.resolve(file)))) {
                fail(file + " of the backup set does not match its SHA-256 in SHA256SUMS");
            }
        }
        Map<String, String> manifest = manifest(dir.resolve("manifest.txt"));
        compare(manifest, "flyway_version", live.flywayVersion());
        compare(manifest, "datasets_by_disposition", live.datasetsByDisposition());
        compare(manifest, "files_in_storage_root", Long.toString(live.filesInStorageRoot()));
    }

    /** Counts regular files under {@code root} without following links, like {@code find root -type f}. */
    public static long countFiles(Path root) {
        try (Stream<Path> paths = Files.walk(root, new FileVisitOption[0])) {
            return paths.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)).count();
        } catch (IOException | RuntimeException e) {
            throw new InvalidStartupSettingException(StorageProperties.ROOT,
                    "could not be read to compare it with the V1 backup set");
        }
    }

    private static void compare(Map<String, String> manifest, String key, String live) {
        String recorded = manifest.get(key);
        if (recorded == null) {
            fail("manifest.txt of the backup set has no " + key);
        }
        if (!recorded.equals(live)) {
            fail("the backup set's " + key + " differs from the live installation; take a new backup with"
                    + " scripts/backup.sh after stopping V1");
        }
    }

    private static Map<String, String> checksums(Path file) {
        Map<String, String> sums = new HashMap<>();
        for (String line : lines(file, "SHA256SUMS")) {
            String[] parts = line.trim().split("\\s+\\*?", 2);
            if (parts.length == 2 && parts[0].matches("[0-9a-fA-F]{64}")) {
                sums.put(parts[1].trim(), parts[0]);
            }
        }
        return sums;
    }

    private static Map<String, String> manifest(Path file) {
        Map<String, String> values = new HashMap<>();
        for (String line : lines(file, "manifest.txt")) {
            int colon = line.indexOf(": ");
            if (colon > 0) {
                values.putIfAbsent(line.substring(0, colon).trim(), line.substring(colon + 2).trim());
            }
        }
        return values;
    }

    private static List<String> lines(Path file, String name) {
        try {
            return Files.readAllLines(file);
        } catch (IOException | RuntimeException e) {
            fail(name + " of the backup set could not be read");
            throw new AssertionError(e);
        }
    }

    private static String sha256(Path file) {
        try (InputStream in = Files.newInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[1 << 16];
            for (int n; (n = in.read(buffer)) != -1; ) {
                digest.update(buffer, 0, n);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException e) {
            fail("a file of the backup set could not be read");
            throw new AssertionError(e);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void fail(String problem) {
        throw new InvalidStartupSettingException(SETTING, problem);
    }
}
