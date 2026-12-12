package io.github.rakshitsharma0402.dataorbit.app;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.SecureRandom;
import java.time.Clock;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.github.rakshitsharma0402.dataorbit.configuration.InvalidStartupSettingException;
import io.github.rakshitsharma0402.dataorbit.identity.api.IdentitySettings;
import io.github.rakshitsharma0402.dataorbit.identity.api.SetupSettings;
import io.github.rakshitsharma0402.dataorbit.identity.application.IdentityService;
import io.github.rakshitsharma0402.dataorbit.identity.domain.PasswordHasher;
import io.github.rakshitsharma0402.dataorbit.identity.domain.SessionTokens;
import io.github.rakshitsharma0402.dataorbit.identity.infrastructure.JdbcIdentityRepository;
import io.github.rakshitsharma0402.dataorbit.kernel.api.CorrelationId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.kernel.infrastructure.JdbcOutbox;
import tools.jackson.databind.json.JsonMapper;

/**
 * Wires the {@code kernel} outbox and the {@code identity} module: its service implements the
 * authentication, account, workspace and membership contracts and the kernel's {@code AccessControl}.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({IdentitySettings.class, SetupSettings.class})
class IdentityConfiguration {

    /** Longest password file read; longer files are refused. */
    private static final int MAX_PASSWORD_FILE_BYTES = 4096;

    @Bean
    DomainEventPublisher domainEventPublisher(JdbcClient jdbc) {
        return new JdbcOutbox(jdbc, JsonMapper.builder().build());
    }

    @Bean
    IdentityService identityService(JdbcClient jdbc, DomainEventPublisher events, IdentitySettings settings,
            PlatformTransactionManager transactionManager, Clock clock) {
        SecureRandom random = new SecureRandom();
        return new IdentityService(new JdbcIdentityRepository(jdbc), events,
                new PasswordHasher(settings.passwordHashIterations(), random), new SessionTokens(random), settings,
                new TransactionTemplate(transactionManager), clock);
    }

    /**
     * Creates the first platform administrator while the context starts, before the web server
     * accepts requests, when {@code dataorbit.setup.*} is set and no account exists yet.
     */
    @Bean
    SmartInitializingSingleton firstAdministratorSetup(SetupSettings setup, IdentityService identity) {
        return () -> {
            if (setup.configured()) {
                identity.setUpFirstAdministrator(setup.adminUsername(), readPassword(setup), CorrelationId.random());
            }
        };
    }

    /** Reads the password file; problems name the setting, never the file's path or content. */
    private static String readPassword(SetupSettings setup) {
        byte[] bytes;
        try (InputStream in = Files.newInputStream(setup.adminPasswordFile())) {
            bytes = in.readNBytes(MAX_PASSWORD_FILE_BYTES + 1);
        } catch (IOException | SecurityException e) {
            throw new InvalidStartupSettingException(SetupSettings.ADMIN_PASSWORD_FILE, "names a file that cannot be read");
        }
        if (bytes.length > MAX_PASSWORD_FILE_BYTES) {
            throw new InvalidStartupSettingException(SetupSettings.ADMIN_PASSWORD_FILE, "names a file that is too large");
        }
        String password = new String(bytes, StandardCharsets.UTF_8);
        if (password.endsWith("\r\n")) {
            password = password.substring(0, password.length() - 2);
        } else if (password.endsWith("\n")) {
            password = password.substring(0, password.length() - 1);
        }
        if (password.length() < 12 || password.length() > 1024) {
            throw new InvalidStartupSettingException(SetupSettings.ADMIN_PASSWORD_FILE,
                    "must hold a password of 12 to 1024 characters");
        }
        return password;
    }
}
