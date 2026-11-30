package io.github.rakshitsharma0402.dataorbit.configuration;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Where DataOrbit keeps stored files, bound once from {@code dataorbit.storage.*} (handbook
 * chapters 10, 14 and 20). Set it with the {@code DATAORBIT_STORAGE_ROOT} environment variable.
 *
 * <p>The root must already exist: DataOrbit never creates or removes it, so a typo can never
 * silently start an empty store. It must be an absolute path to a directory this process can read,
 * write and search. Symbolic links in the configured path are allowed; the storage adapter resolves
 * the real path once and refuses any link below it. Messages name the setting, never the path.
 *
 * @param root the storage root, as an absolute path
 */
@ConfigurationProperties(prefix = "dataorbit.storage")
public record StorageProperties(String root) {

    static final String ROOT = "dataorbit.storage.root";

    public StorageProperties {
        validateRoot(root);
    }

    /** The validated root as a path. */
    public Path rootPath() {
        return Path.of(root);
    }

    private static void validateRoot(String root) {
        RequiredSetting.requirePresent(ROOT, root,
                "set the DATAORBIT_STORAGE_ROOT environment variable to an existing directory (see docs/setup.md)");
        if (root.startsWith("~")) {
            throw new InvalidStartupSettingException(ROOT, "must be an absolute path; ~ is not expanded");
        }
        Path path;
        try {
            path = Path.of(root);
        } catch (InvalidPathException e) {
            throw new InvalidStartupSettingException(ROOT, "must be a valid path");
        }
        if (!path.isAbsolute()) {
            throw new InvalidStartupSettingException(ROOT, "must be an absolute path");
        }
        if (!Files.exists(path)) {
            throw new InvalidStartupSettingException(ROOT, "must be an existing directory; DataOrbit never creates it");
        }
        if (!Files.isDirectory(path)) {
            throw new InvalidStartupSettingException(ROOT, "must be a directory");
        }
        if (!Files.isReadable(path) || !Files.isWritable(path) || !Files.isExecutable(path)) {
            throw new InvalidStartupSettingException(ROOT, "must be readable, writable and searchable by DataOrbit");
        }
    }
}
