package io.github.rakshitsharma0402.dataorbit.app;

import io.github.rakshitsharma0402.dataorbit.catalog.application.CatalogService;
import io.github.rakshitsharma0402.dataorbit.delivery.application.DeliveryService;
import io.github.rakshitsharma0402.dataorbit.delivery.application.ExportJobHandler;
import io.github.rakshitsharma0402.dataorbit.delivery.infrastructure.JdbcExportRepository;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobCommands;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessControl;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Wires the {@code delivery} module: export requests and history, verified downloads, and the
 * {@code EXPORT} job handler, which the executor finds among the {@code JobHandler} beans.
 */
@Configuration(proxyBeanMethods = false)
class DeliveryConfiguration {

    @Bean
    JdbcExportRepository exportRepository(JdbcClient jdbc) {
        return new JdbcExportRepository(jdbc);
    }

    @Bean
    DeliveryService deliveryService(JdbcExportRepository repository, CatalogService catalog, JobCommands jobs,
            StorageService storage, DomainEventPublisher events, AccessControl access,
            PlatformTransactionManager transactionManager, Clock clock) {
        return new DeliveryService(repository, catalog, jobs, storage, events, access,
                new TransactionTemplate(transactionManager), clock);
    }

    @Bean
    ExportJobHandler exportJobHandler(JdbcExportRepository repository, CatalogService catalog, StorageService storage,
            DomainEventPublisher events, PlatformTransactionManager transactionManager, Clock clock) {
        return new ExportJobHandler(repository, catalog, storage, events, new TransactionTemplate(transactionManager),
                clock);
    }
}
