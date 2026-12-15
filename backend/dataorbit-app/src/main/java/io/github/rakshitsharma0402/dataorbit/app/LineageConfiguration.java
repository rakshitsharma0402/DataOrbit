package io.github.rakshitsharma0402.dataorbit.app;

import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogQueries;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionState;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionSummary;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessControl;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.lineage.api.VersionAvailability;
import io.github.rakshitsharma0402.dataorbit.lineage.application.LineageDeletionGuard;
import io.github.rakshitsharma0402.dataorbit.lineage.application.LineageService;
import io.github.rakshitsharma0402.dataorbit.lineage.infrastructure.JdbcLineageRepository;
import java.time.Clock;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Wires the {@code lineage} module: recording and graph queries, and the deletion guard that keeps
 * a version while a version created from it is available. The catalog asks the guard, and the guard
 * asks the catalog which versions are available, so the catalog is looked up only when the guard
 * runs.
 */
@Configuration(proxyBeanMethods = false)
class LineageConfiguration {

    @Bean
    JdbcLineageRepository lineageRepository(JdbcClient jdbc) {
        return new JdbcLineageRepository(jdbc);
    }

    @Bean
    LineageService lineageService(JdbcLineageRepository repository, DomainEventPublisher events, AccessControl access,
            Clock clock) {
        return new LineageService(repository, events, access, clock);
    }

    @Bean
    LineageDeletionGuard lineageDeletionGuard(JdbcLineageRepository repository, ObjectProvider<CatalogQueries> catalog) {
        VersionAvailability availability = (context, versions) -> catalog.getObject().summarize(context, versions)
                .stream()
                .filter(v -> v.state() == VersionState.AVAILABLE)
                .map(VersionSummary::versionId)
                .collect(Collectors.toSet());
        return new LineageDeletionGuard(repository, availability);
    }
}
