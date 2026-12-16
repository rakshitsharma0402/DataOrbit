package io.github.rakshitsharma0402.dataorbit.app;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.springframework.boot.flyway.autoconfigure.FlywayConfigurationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import io.github.rakshitsharma0402.dataorbit.configuration.ClassificationProperties;
import io.github.rakshitsharma0402.dataorbit.configuration.DataOrbitProperties;
import io.github.rakshitsharma0402.dataorbit.configuration.LoopbackBindAddress;
import io.github.rakshitsharma0402.dataorbit.configuration.RequiredSetting;
import io.github.rakshitsharma0402.dataorbit.configuration.StorageProperties;
import io.github.rakshitsharma0402.dataorbit.configuration.UploadProperties;
import io.github.rakshitsharma0402.dataorbit.configuration.V1BackupSet;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.CsvValidationPolicy;

/**
 * Database assembly. Flyway itself is configured by Spring Boot from {@code spring.flyway.*}
 * (ADR-0001); this class only adds DataOrbit's startup checks.
 */
@Configuration(proxyBeanMethods = false)
class DatabaseConfiguration {

    static final String PASSWORD_SETTING = "spring.datasource.password";

    /**
     * Runs DataOrbit's startup checks before Flyway touches the database.
     *
     * <p>Spring Boot applies every {@link FlywayConfigurationCustomizer} before it migrates. Requiring
     * the validated settings as parameters, and checking the password here, guarantees that an
     * invalid setting stops startup before any SQL runs (handbook chapter 14). Without it, the order
     * would depend on bean creation order, which nothing promises. The customizer itself changes no
     * Flyway setting; on a V1 database it also requires the matching backup set ({@link V1BackupSet}).
     */
    @Bean
    FlywayConfigurationCustomizer validateSettingsBeforeMigrating(
            LoopbackBindAddress bindAddress, DataOrbitProperties properties, StorageProperties storage,
            UploadProperties upload, CsvValidationPolicy csvValidationPolicy, ClassificationProperties classification,
            Environment environment) {
        RequiredSetting.requirePresent(PASSWORD_SETTING, databasePassword(environment),
                "set the DATAORBIT_DB_PASSWORD environment variable (see docs/setup.md)");
        return configuration -> {
            // Changes no Flyway setting. On a V1 database that holds data (a datasets table not yet
            // archived by V24, with rows), the configured backup set must match before any migration
            // runs (specification 07, step 5). An empty V1 database has nothing a backup could restore.
            String backup = environment.getProperty(V1BackupSet.SETTING);
            try (Connection connection = configuration.getDataSource().getConnection()) {
                if (isV1Database(connection, configuration.getDefaultSchema())) {
                    V1BackupSet.verify(backup, liveFacts(connection, configuration.getDefaultSchema(), storage));
                }
            } catch (SQLException e) {
                throw new IllegalStateException("The database could not be checked before migrating", e);
            }
        };
    }

    private static boolean isV1Database(Connection connection, String schema) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT to_regclass(quote_ident(coalesce(?, current_schema())) || '.datasets') IS NOT NULL")) {
            statement.setString(1, schema);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next() || !rows.getBoolean(1)) {
                    return false;
                }
            }
        }
        String prefix = schema == null ? "" : "\"" + schema.replace("\"", "\"\"") + "\".";
        return single(connection, "SELECT EXISTS (SELECT 1 FROM " + prefix + "datasets)::text").equals("true");
    }

    /** The live facts, measured with the same SQL as {@code scripts/backup.sh}. */
    private static V1BackupSet.LiveFacts liveFacts(Connection connection, String schema, StorageProperties storage)
            throws SQLException {
        String prefix = schema == null ? "" : "\"" + schema.replace("\"", "\"\"") + "\".";
        String version = single(connection, "SELECT max(version::int)::text FROM " + prefix
                + "flyway_schema_history WHERE success");
        String datasets = single(connection, "SELECT coalesce(string_agg(disposition || '=' || n, ' '"
                + " ORDER BY disposition), 'none') FROM (SELECT disposition, count(*) n FROM " + prefix
                + "datasets GROUP BY disposition) d");
        return new V1BackupSet.LiveFacts(version == null ? "" : version, datasets,
                V1BackupSet.countFiles(storage.rootPath()));
    }

    private static String single(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(sql)) {
            return rows.next() ? rows.getString(1) : null;
        }
    }

    /** The configured password, or {@code null} if it refers to an environment variable that is not set. */
    private static String databasePassword(Environment environment) {
        try {
            return environment.getProperty(PASSWORD_SETTING);
        } catch (IllegalArgumentException unresolvablePlaceholder) {
            return null;
        }
    }
}
