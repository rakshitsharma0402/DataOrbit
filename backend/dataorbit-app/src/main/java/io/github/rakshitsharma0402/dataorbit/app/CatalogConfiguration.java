package io.github.rakshitsharma0402.dataorbit.app;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogSettings;
import io.github.rakshitsharma0402.dataorbit.catalog.api.TierChoice;
import io.github.rakshitsharma0402.dataorbit.catalog.api.TierPolicy;
import io.github.rakshitsharma0402.dataorbit.catalog.application.VersionUploadService;
import io.github.rakshitsharma0402.dataorbit.classification.ClassificationPolicy;
import io.github.rakshitsharma0402.dataorbit.configuration.PolicyRevision;
import io.github.rakshitsharma0402.dataorbit.formats.api.DataFormats;
import io.github.rakshitsharma0402.dataorbit.formats.application.SchemaService;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.JdbcSchemaRepository;
import io.github.rakshitsharma0402.dataorbit.catalog.application.CatalogService;
import io.github.rakshitsharma0402.dataorbit.catalog.application.SchemaBackfillJobHandler;
import io.github.rakshitsharma0402.dataorbit.catalog.infrastructure.JdbcCatalogRepository;
import io.github.rakshitsharma0402.dataorbit.configuration.InvalidStartupSettingException;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskCommands;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessControl;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DeletionGuard;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;

/**
 * Wires the {@code catalog} module. Its service implements the asset, version and query contracts
 * and the {@code VERSION_PURGE} task handler. {@code dataorbit.catalog.deletion-retention} (default
 * 7 days) is how long a deleted version keeps its bytes.
 */
@Configuration(proxyBeanMethods = false)
class CatalogConfiguration {

    static final String RETENTION = "dataorbit.catalog.deletion-retention";

    @Bean
    CatalogSettings catalogSettings(@Value("${" + RETENTION + ":7d}") Duration retention) {
        try {
            return new CatalogSettings(retention);
        } catch (IllegalArgumentException e) {
            throw new InvalidStartupSettingException(RETENTION, "must be between 1 hour and 365 days");
        }
    }

    /** The tier of a new version: the effective classification policy revision, by exact size. */
    @Bean
    TierPolicy tierPolicy(ClassificationPolicy policy, PolicyRevision revision) {
        return size -> new TierChoice(policy.tierFor(size), revision.policyId(), revision.revision());
    }

    @Bean
    SchemaService schemaService(JdbcClient jdbc, DomainEventPublisher events, AccessControl access,
            PlatformTransactionManager transactionManager, Clock clock) {
        return new SchemaService(new JdbcSchemaRepository(jdbc), events, access,
                new TransactionTemplate(transactionManager), clock);
    }

    /** Version uploads, capped at {@code dataorbit.ingestion.upload.max-bytes} like V1 uploads. */
    @Bean
    VersionUploadService versionUploadService(AccessControl access, CatalogService catalog, DataFormats formats,
            SchemaService schemas, StorageService storage, TierPolicy tiers,
            PlatformTransactionManager transactionManager, @Value("${dataorbit.ingestion.upload.max-bytes}") long maxBytes) {
        return new VersionUploadService(access, catalog, catalog, formats, schemas, storage, tiers,
                new TransactionTemplate(transactionManager), maxBytes);
    }

    /** The one-time job that records the schemas of the versions migrated from V1 (V24). */
    @Bean
    SchemaBackfillJobHandler schemaBackfillJobHandler(JdbcClient jdbc, DataFormats formats, SchemaService schemas,
            StorageService storage, PlatformTransactionManager transactionManager) {
        return new SchemaBackfillJobHandler(new JdbcCatalogRepository(jdbc), formats, schemas, storage,
                new TransactionTemplate(transactionManager));
    }

    @Bean
    CatalogService catalogService(JdbcClient jdbc, DomainEventPublisher events, AccessControl access,
            TaskCommands tasks, StorageService storage, ObjectProvider<DeletionGuard> guards, CatalogSettings settings,
            PlatformTransactionManager transactionManager, Clock clock) {
        List<DeletionGuard> all = guards.orderedStream().toList();
        return new CatalogService(new JdbcCatalogRepository(jdbc), events, access, tasks, storage, all, settings,
                new TransactionTemplate(transactionManager), clock);
    }
}
