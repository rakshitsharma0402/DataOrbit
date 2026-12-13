package io.github.rakshitsharma0402.dataorbit.app;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessControl;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.pipelines.application.PipelineService;
import io.github.rakshitsharma0402.dataorbit.pipelines.domain.DefinitionValidator;
import io.github.rakshitsharma0402.dataorbit.pipelines.infrastructure.JdbcPipelineRepository;
import io.github.rakshitsharma0402.dataorbit.processing.api.SqlInspector;
import io.github.rakshitsharma0402.dataorbit.processing.infrastructure.DuckDbSqlInspector;
import java.time.Clock;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Assembles v2 pipelines: definitions, versions and validation (V2 M4, #113). */
@Configuration(proxyBeanMethods = false)
class PipelinesConfiguration {

    @Bean
    SqlInspector sqlInspector() {
        return new DuckDbSqlInspector();
    }

    @Bean
    PipelineService pipelineService(JdbcClient jdbc, SqlInspector sql, DomainEventPublisher events,
            AccessControl access, PlatformTransactionManager transactionManager, Clock clock) {
        return new PipelineService(new JdbcPipelineRepository(jdbc), new DefinitionValidator(sql), events, access,
                new TransactionTemplate(transactionManager), clock, List.of());
    }
}
