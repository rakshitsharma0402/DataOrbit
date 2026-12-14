package io.github.rakshitsharma0402.dataorbit.app;

import io.github.rakshitsharma0402.dataorbit.catalog.api.TierPolicy;
import io.github.rakshitsharma0402.dataorbit.catalog.application.CatalogService;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobCommands;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobQueries;
import io.github.rakshitsharma0402.dataorbit.execution.application.ScheduleService;
import io.github.rakshitsharma0402.dataorbit.formats.api.DataFormats;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaCommands;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaQueries;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessControl;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.lineage.api.LineageRecorder;
import io.github.rakshitsharma0402.dataorbit.pipelines.application.PipelineJobHandler;
import io.github.rakshitsharma0402.dataorbit.pipelines.application.PipelineRepository;
import io.github.rakshitsharma0402.dataorbit.pipelines.application.PipelineRunService;
import io.github.rakshitsharma0402.dataorbit.pipelines.application.PipelineScheduling;
import io.github.rakshitsharma0402.dataorbit.pipelines.application.PipelineService;
import io.github.rakshitsharma0402.dataorbit.pipelines.application.RunPlanner;
import io.github.rakshitsharma0402.dataorbit.pipelines.application.RunStepRepository;
import io.github.rakshitsharma0402.dataorbit.pipelines.domain.DefinitionValidator;
import io.github.rakshitsharma0402.dataorbit.pipelines.infrastructure.JdbcPipelineRepository;
import io.github.rakshitsharma0402.dataorbit.pipelines.infrastructure.JdbcRunStepRepository;
import io.github.rakshitsharma0402.dataorbit.processing.api.SqlInspector;
import io.github.rakshitsharma0402.dataorbit.processing.api.TransformationEngine;
import io.github.rakshitsharma0402.dataorbit.processing.infrastructure.DuckDbSettings;
import io.github.rakshitsharma0402.dataorbit.processing.infrastructure.DuckDbSqlInspector;
import io.github.rakshitsharma0402.dataorbit.processing.infrastructure.DuckDbTransformationEngine;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import java.time.Clock;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Assembles v2 pipelines: definitions, versions and validation (#113), and runs with their planner, job
 * handler and the DuckDB transformation engine (#114), which uses the processing settings of
 * {@link FormatsConfiguration}.
 */
@Configuration(proxyBeanMethods = false)
class PipelinesConfiguration {

    @Bean
    SqlInspector sqlInspector() {
        return new DuckDbSqlInspector();
    }

    @Bean
    TransformationEngine transformationEngine(DuckDbSettings settings) {
        return new DuckDbTransformationEngine(settings);
    }

    @Bean
    PipelineRepository pipelineRepository(JdbcClient jdbc) {
        return new JdbcPipelineRepository(jdbc);
    }

    @Bean
    RunStepRepository runStepRepository(JdbcClient jdbc) {
        return new JdbcRunStepRepository(jdbc);
    }

    @Bean
    RunPlanner runPlanner(CatalogService catalog, SchemaQueries schemas, TransformationEngine engine) {
        return new RunPlanner(catalog, schemas, engine);
    }

    @Bean
    PipelineService pipelineService(PipelineRepository repository, SqlInspector sql, DomainEventPublisher events,
            AccessControl access, PlatformTransactionManager transactionManager, Clock clock,
            PipelineScheduling scheduling) {
        return new PipelineService(repository, new DefinitionValidator(sql), events, access,
                new TransactionTemplate(transactionManager), clock, List.of(scheduling));
    }

    /** Schedules follow the active version and start runs when due (#116). */
    @Bean
    PipelineScheduling pipelineScheduling(ScheduleService schedules, PipelineRepository repository,
            PipelineRunService runs, AccessControl access) {
        return new PipelineScheduling(schedules, schedules, repository, runs, access);
    }

    @Bean
    PipelineRunService pipelineRunService(PipelineRepository repository, RunStepRepository steps, RunPlanner planner,
            JobCommands jobs, JobQueries jobQueries, DomainEventPublisher events, AccessControl access,
            PlatformTransactionManager transactionManager, Clock clock) {
        return new PipelineRunService(repository, steps, planner, jobs, jobQueries, events, access,
                new TransactionTemplate(transactionManager), clock);
    }

    @Bean
    PipelineJobHandler pipelineJobHandler(PipelineRepository repository, RunStepRepository steps, RunPlanner planner,
            CatalogService catalog, DataFormats formats, SchemaCommands schemas, LineageRecorder lineage,
            TransformationEngine engine, StorageService storage, TierPolicy tiers, DomainEventPublisher events,
            PlatformTransactionManager transactionManager, Clock clock) {
        return new PipelineJobHandler(repository, steps, planner, catalog, catalog, catalog, formats, schemas, lineage,
                engine, storage, tiers, events, new TransactionTemplate(transactionManager), clock);
    }
}
