package io.github.rakshitsharma0402.dataorbit.app;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessControl;
import io.github.rakshitsharma0402.dataorbit.observability.api.HealthProbe;
import io.github.rakshitsharma0402.dataorbit.observability.application.OverviewProjection;
import io.github.rakshitsharma0402.dataorbit.observability.application.OverviewService;
import io.github.rakshitsharma0402.dataorbit.observability.infrastructure.JdbcOverviewRepository;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Wires the overview (specification 02, section 2.13): the projection the outbox relay delivers
 * counted events to, rebuilt from its recorded changes at every start, and the overview query, which
 * reads the application's health from the actuator's health endpoint.
 */
@Configuration(proxyBeanMethods = false)
class ObservabilityConfiguration {

    @Bean
    JdbcOverviewRepository overviewRepository(JdbcClient jdbc) {
        return new JdbcOverviewRepository(jdbc);
    }

    @Bean(initMethod = "rebuild")
    OverviewProjection overviewProjection(JdbcOverviewRepository repository,
            PlatformTransactionManager transactionManager) {
        return new OverviewProjection(repository, new TransactionTemplate(transactionManager));
    }

    @Bean
    OverviewService overviewService(JdbcOverviewRepository repository, AccessControl access,
            ObjectProvider<HealthEndpoint> health, Clock clock) {
        HealthProbe probe = () -> {
            HealthEndpoint endpoint = health.getIfAvailable();
            return endpoint == null ? "UNKNOWN" : endpoint.health().getStatus().getCode();
        };
        return new OverviewService(repository, access, probe, clock);
    }
}
