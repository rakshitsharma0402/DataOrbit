package io.github.rakshitsharma0402.dataorbit.app;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import io.github.rakshitsharma0402.dataorbit.status.JobCommands;
import io.github.rakshitsharma0402.dataorbit.status.MaintenanceCommands;
import io.github.rakshitsharma0402.dataorbit.status.StatusQueries;
import io.github.rakshitsharma0402.dataorbit.status.UploadCommands;

/**
 * The concrete PostgreSQL adapters for the operational persistence ports (handbook chapters 05 and
 * 13). Business modules receive only the ports.
 */
@Configuration(proxyBeanMethods = false)
class PersistenceConfiguration {

    @Bean
    UploadCommands uploadCommands(JdbcClient jdbc, TransactionTemplate transaction, Clock clock) {
        return new JdbcUploadCommands(jdbc, transaction, clock);
    }

    @Bean
    JobCommands jobCommands(JdbcClient jdbc, TransactionTemplate transaction, Clock clock) {
        return new JdbcJobCommands(jdbc, transaction, clock);
    }

    @Bean
    StatusQueries statusQueries(JdbcClient jdbc, TransactionTemplate transaction) {
        return new JdbcStatusQueries(jdbc, transaction);
    }

    @Bean
    MaintenanceCommands maintenanceCommands(JdbcClient jdbc, TransactionTemplate transaction) {
        return new JdbcMaintenanceCommands(jdbc, transaction);
    }
}
