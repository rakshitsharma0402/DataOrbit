package io.github.rakshitsharma0402.dataorbit.app;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessControl;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.quality.application.QualityService;
import io.github.rakshitsharma0402.dataorbit.quality.infrastructure.JdbcQualityRepository;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Assembles v2 quality: rule sets, evaluation, reports and profiles (V2 M3, #109). */
@Configuration(proxyBeanMethods = false)
class QualityConfiguration {

    @Bean
    QualityService qualityService(JdbcClient jdbc, DomainEventPublisher events, AccessControl access,
            PlatformTransactionManager transactionManager, Clock clock) {
        return new QualityService(new JdbcQualityRepository(jdbc), events, access,
                new TransactionTemplate(transactionManager), clock);
    }
}
