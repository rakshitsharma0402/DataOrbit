package io.github.rakshitsharma0402.dataorbit.identity.api;

import java.nio.file.Path;
import java.util.Optional;

import org.springframework.boot.context.properties.ConfigurationProperties;

import io.github.rakshitsharma0402.dataorbit.configuration.InvalidStartupSettingException;

/**
 * First-administrator setup, bound from {@code dataorbit.setup.*} (specification 07, section 5,
 * step 4). Used only while no account exists: the first start creates a platform administrator who
 * administers the default workspace. Both settings are given together or not at all.
 *
 * @param adminUsername     the first administrator's login name
 * @param adminPasswordFile a file holding only the password (a trailing line break is ignored), so
 *                          the password is never on a command line or in an environment listing
 */
@ConfigurationProperties(prefix = "dataorbit.setup")
public record SetupSettings(String adminUsername, Path adminPasswordFile) {

    public static final String ADMIN_USERNAME = "dataorbit.setup.admin-username";
    public static final String ADMIN_PASSWORD_FILE = "dataorbit.setup.admin-password-file";

    public SetupSettings {
        adminUsername = adminUsername == null || adminUsername.isBlank() ? null : adminUsername.strip();
        if (adminUsername != null && adminPasswordFile == null) {
            throw new InvalidStartupSettingException(ADMIN_PASSWORD_FILE, "is required when " + ADMIN_USERNAME + " is set");
        }
        if (adminUsername == null && adminPasswordFile != null) {
            throw new InvalidStartupSettingException(ADMIN_USERNAME, "is required when " + ADMIN_PASSWORD_FILE + " is set");
        }
    }

    /** Whether a first administrator is configured. */
    public boolean configured() {
        return adminUsername != null;
    }

    /** The first administrator's username, if configured. */
    public Optional<String> username() {
        return Optional.ofNullable(adminUsername);
    }
}
