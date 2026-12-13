package io.github.rakshitsharma0402.dataorbit.app;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.core.env.Environment;

import io.github.rakshitsharma0402.dataorbit.execution.infrastructure.OwnershipWatch;
import io.github.rakshitsharma0402.dataorbit.execution.infrastructure.RuntimeOwnership;
import io.github.rakshitsharma0402.dataorbit.status.ApplicationRunId;

/**
 * Takes exclusive runtime ownership at startup (ADR-0002).
 *
 * <p>The ownership bean depends on Flyway's initializer, so the lock is taken after migrations.
 * Spring creates singleton beans before the embedded web server accepts connections, so the lock is
 * held before any request can arrive; if it cannot be taken, startup fails and the server never
 * listens. The {@link ApplicationRunId} bean exists only once the lock is held.
 *
 * <p>While running, {@link OwnershipWatch} checks the lock every {@link OwnershipWatch#INTERVAL}. If
 * it is lost, the application context is closed: the web server stops accepting requests and the
 * process ends (decision AQ).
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

    /** The run ID in the kernel's type: runtime ownership belongs to {@code execution} (specification 01, section 5). */
    @Bean
    io.github.rakshitsharma0402.dataorbit.kernel.api.ApplicationRunId kernelApplicationRunId(RuntimeOwnership ownership) {
        return ownership.runId();
    }

    /** The same run ID in the V1 type, for the V1 modules until they retire in M6. */
    @Bean
    ApplicationRunId applicationRunId(io.github.rakshitsharma0402.dataorbit.kernel.api.ApplicationRunId runId) {
        return new ApplicationRunId(runId.value());
    }

    @Bean(destroyMethod = "close")
    OwnershipWatch ownershipWatch(RuntimeOwnership ownership, ConfigurableApplicationContext context) {
        // Closed from a separate thread: closing destroys this watch, whose scheduler runs the check.
        Runnable shutDown = () -> new Thread(context::close, "dataorbit-ownership-lost").start();
        return new OwnershipWatch(ownership::stillHeld, shutDown, OwnershipWatch.INTERVAL);
    }
}
