package io.github.rakshitsharma0402.dataorbit.app;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.core.env.Environment;

import io.github.rakshitsharma0402.dataorbit.status.ApplicationRunId;

/**
 * Takes exclusive runtime ownership at startup (ADR-0002).
 *
 * <p>The ownership bean depends on Flyway's initializer, so the lock is taken after migrations.
 * Spring creates singleton beans before the embedded web server accepts connections, so the lock is
 * held before any request can arrive; if it cannot be taken, startup fails and the server never
 * listens. The {@link ApplicationRunId} bean exists only once the lock is held.
 */
@Configuration(proxyBeanMethods = false)
class RuntimeOwnershipConfiguration {

    private static final Logger LOG = LoggerFactory.getLogger(RuntimeOwnershipConfiguration.class);

    @Bean(destroyMethod = "close")
    @DependsOn("flywayInitializer")
    RuntimeOwnership runtimeOwnership(Environment environment) {
        RuntimeOwnership ownership = RuntimeOwnership.acquire(
                environment.getRequiredProperty("spring.datasource.url"),
                environment.getProperty("spring.datasource.username"),
                environment.getProperty(DatabaseConfiguration.PASSWORD_SETTING));
        LOG.info("DataOrbit run {} owns database '{}'", ownership.runId(), ownership.database());
        return ownership;
    }

    @Bean
    ApplicationRunId applicationRunId(RuntimeOwnership ownership) {
        return ownership.runId();
    }
}
