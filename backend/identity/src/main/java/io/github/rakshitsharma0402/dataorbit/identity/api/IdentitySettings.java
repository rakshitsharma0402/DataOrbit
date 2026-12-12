package io.github.rakshitsharma0402.dataorbit.identity.api;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

import io.github.rakshitsharma0402.dataorbit.configuration.InvalidStartupSettingException;
import io.github.rakshitsharma0402.dataorbit.configuration.NumericSetting;

/**
 * Settings of the identity domain, bound from {@code dataorbit.identity.*} (book section 7.6:
 * central loading, domain-owned validation). An invalid value stops startup with the setting's name.
 *
 * @param sessionIdleTimeout          a session ends after this long without a request (default 30 minutes)
 * @param sessionAbsoluteTimeout      a session ends this long after sign-in at the latest (default 12 hours)
 * @param loginWindow                 the window in which failed sign-ins are counted (default 15 minutes)
 * @param loginMaxFailuresPerUsername failed sign-ins per username in the window before {@code 429} (default 5)
 * @param loginMaxFailuresPerClient   failed sign-ins per client address in the window before {@code 429} (default 20)
 * @param passwordHashIterations      PBKDF2-HMAC-SHA256 iterations for new hashes (default 600,000; at least 100,000)
 */
@ConfigurationProperties(prefix = "dataorbit.identity")
public record IdentitySettings(
        Duration sessionIdleTimeout,
        Duration sessionAbsoluteTimeout,
        Duration loginWindow,
        Integer loginMaxFailuresPerUsername,
        Integer loginMaxFailuresPerClient,
        Integer passwordHashIterations) {

    public static final int MIN_PASSWORD_HASH_ITERATIONS = 100_000;

    public IdentitySettings {
        sessionIdleTimeout = sessionIdleTimeout == null ? Duration.ofMinutes(30) : sessionIdleTimeout;
        sessionAbsoluteTimeout = sessionAbsoluteTimeout == null ? Duration.ofHours(12) : sessionAbsoluteTimeout;
        loginWindow = loginWindow == null ? Duration.ofMinutes(15) : loginWindow;
        loginMaxFailuresPerUsername = loginMaxFailuresPerUsername == null ? 5 : loginMaxFailuresPerUsername;
        loginMaxFailuresPerClient = loginMaxFailuresPerClient == null ? 20 : loginMaxFailuresPerClient;
        passwordHashIterations = passwordHashIterations == null ? 600_000 : passwordHashIterations;

        NumericSetting.requirePositive("dataorbit.identity.session-idle-timeout", sessionIdleTimeout);
        NumericSetting.requirePositive("dataorbit.identity.session-absolute-timeout", sessionAbsoluteTimeout);
        NumericSetting.requirePositive("dataorbit.identity.login-window", loginWindow);
        NumericSetting.requirePositive("dataorbit.identity.login-max-failures-per-username", loginMaxFailuresPerUsername);
        NumericSetting.requirePositive("dataorbit.identity.login-max-failures-per-client", loginMaxFailuresPerClient);
        NumericSetting.requireAtLeast("dataorbit.identity.password-hash-iterations", passwordHashIterations,
                MIN_PASSWORD_HASH_ITERATIONS);
        if (sessionIdleTimeout.compareTo(sessionAbsoluteTimeout) > 0) {
            throw new InvalidStartupSettingException("dataorbit.identity.session-idle-timeout",
                    "must not be longer than dataorbit.identity.session-absolute-timeout");
        }
    }

    /** The defaults. */
    public static IdentitySettings defaults() {
        return new IdentitySettings(null, null, null, null, null, null);
    }
}
