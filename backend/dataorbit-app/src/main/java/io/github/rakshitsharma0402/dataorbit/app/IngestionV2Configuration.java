package io.github.rakshitsharma0402.dataorbit.app;

import io.github.rakshitsharma0402.dataorbit.catalog.api.TierPolicy;
import io.github.rakshitsharma0402.dataorbit.configuration.InvalidStartupSettingException;
import io.github.rakshitsharma0402.dataorbit.catalog.application.CatalogService;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobCommands;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobQueries;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskCommands;
import io.github.rakshitsharma0402.dataorbit.extensions.api.ConnectorRegistry;
import io.github.rakshitsharma0402.dataorbit.extensions.api.DestinationConnector;
import io.github.rakshitsharma0402.dataorbit.extensions.api.SourceConnector;
import io.github.rakshitsharma0402.dataorbit.extensions.application.DefaultConnectorRegistry;
import io.github.rakshitsharma0402.dataorbit.formats.api.DataFormats;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaCommands;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.IngestionSettings;
import io.github.rakshitsharma0402.dataorbit.ingestion.application.IngestionJobHandler;
import io.github.rakshitsharma0402.dataorbit.ingestion.application.IngestionRepository;
import io.github.rakshitsharma0402.dataorbit.ingestion.application.IngestionService;
import io.github.rakshitsharma0402.dataorbit.ingestion.application.QuarantineExpiryHandler;
import io.github.rakshitsharma0402.dataorbit.ingestion.application.StagingCleanupHandler;
import io.github.rakshitsharma0402.dataorbit.ingestion.application.UploadRecovery;
import io.github.rakshitsharma0402.dataorbit.ingestion.application.V1ImportVerification;
import io.github.rakshitsharma0402.dataorbit.ingestion.infrastructure.FileUploadConnector;
import io.github.rakshitsharma0402.dataorbit.ingestion.infrastructure.JdbcIngestionRepository;
import io.github.rakshitsharma0402.dataorbit.ingestion.infrastructure.JdbcV1ImportRecords;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessControl;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.lineage.application.LineageService;
import io.github.rakshitsharma0402.dataorbit.quality.application.QualityService;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Assembles v2 ingestion (specification 02, section 2.5) with the connector registry and lineage
 * recording it uses. The V1 upload service stays in {@link IngestionConfiguration} until M6.
 */
@Configuration(proxyBeanMethods = false)
class IngestionV2Configuration {

    private static final Logger LOG = LoggerFactory.getLogger(IngestionV2Configuration.class);

    /** The provider name of the local storage adapter, the only adapter in v2. */
    private static final String LOCAL_PROVIDER = "local";

    private static final String RETENTION = "dataorbit.ingestion.quarantine-retention";

    @Bean
    IngestionSettings ingestionSettings(@Value("${dataorbit.ingestion.upload.max-bytes}") long maxBytes,
            @Value("${" + RETENTION + ":7d}") Duration retention) {
        if (retention.compareTo(Duration.ofHours(1)) < 0 || retention.compareTo(Duration.ofDays(365)) > 0) {
            throw new InvalidStartupSettingException(RETENTION, "must be between 1 hour and 365 days");
        }
        return new IngestionSettings(maxBytes, retention, LOCAL_PROVIDER);
    }

    @Bean
    FileUploadConnector fileUploadConnector() {
        return new FileUploadConnector();
    }

    @Bean
    ConnectorRegistry connectorRegistry(ObjectProvider<SourceConnector> sources,
            ObjectProvider<DestinationConnector> destinations) {
        return new DefaultConnectorRegistry(sources.orderedStream().toList(), destinations.orderedStream().toList());
    }

    @Bean
    JdbcIngestionRepository ingestionV2Repository(JdbcClient jdbc) {
        return new JdbcIngestionRepository(jdbc);
    }

    @Bean
    IngestionService ingestionV2Service(AccessControl access, IngestionRepository repository,
            ConnectorRegistry connectors, CatalogService catalog, DataFormats formats, JobCommands jobs,
            JobQueries jobQueries, StorageService storage, DomainEventPublisher events,
            PlatformTransactionManager transactionManager, Clock clock, ApplicationRunId run,
            IngestionSettings settings) {
        return new IngestionService(access, repository, connectors, catalog, formats, jobs, jobQueries, storage,
                events, new TransactionTemplate(transactionManager), clock, run, settings);
    }

    @Bean
    IngestionJobHandler ingestionJobHandler(IngestionRepository repository, CatalogService catalog,
            DataFormats formats, SchemaCommands schemas, LineageService lineage, QualityService quality,
            TaskCommands tasks, StorageService storage, TierPolicy tiers, DomainEventPublisher events, Clock clock,
            IngestionSettings settings) {
        return new IngestionJobHandler(repository, catalog, catalog, catalog, formats, schemas, lineage, quality,
                tasks, storage, tiers, events, clock, settings);
    }

    /**
     * The stored-object check of the V1 data migration: runs once all singletons exist, which is before
     * the web server accepts a connection, and stops startup on any difference.
     */
    @Bean
    SmartInitializingSingleton v1ImportVerification(JdbcClient jdbc, CatalogService catalog, TaskCommands tasks,
            StorageService storage, Clock clock) {
        V1ImportVerification verification = new V1ImportVerification(new JdbcV1ImportRecords(jdbc), catalog, tasks,
                storage, clock);
        return verification::verifyIfPending;
    }

    @Bean
    StagingCleanupHandler stagingCleanupHandler(IngestionRepository repository, StorageService storage) {
        return new StagingCleanupHandler(repository, storage);
    }

    @Bean
    QuarantineExpiryHandler quarantineExpiryHandler(IngestionRepository repository, StorageService storage,
            DomainEventPublisher events, Clock clock) {
        return new QuarantineExpiryHandler(repository, storage, events, clock);
    }

    /**
     * Settles uploads a previous run left {@code UPLOADING}, at startup, while this run holds the
     * ownership lock (the run ID exists only then).
     */
    @Bean
    IngestionStartupRecovery ingestionStartupRecovery(IngestionRepository repository, StorageService storage,
            DomainEventPublisher events, PlatformTransactionManager transactionManager, Clock clock,
            ApplicationRunId run, IngestionSettings settings) {
        UploadRecovery.Report report = new UploadRecovery(repository, storage, events,
                new TransactionTemplate(transactionManager), clock, run, settings).recoverAbandonedUploads();
        if (report.released() + report.recoveryRequired() > 0) {
            LOG.info("Ingestion startup recovery: {} uploads released, {} marked for recovery", report.released(),
                    report.recoveryRequired());
        }
        return new IngestionStartupRecovery(report);
    }

    /** Proof that ingestion startup recovery has run, and what it did. */
    record IngestionStartupRecovery(UploadRecovery.Report report) {}
}
