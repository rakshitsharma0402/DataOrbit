package io.github.rakshitsharma0402.dataorbit.app;

import java.time.Clock;
import java.time.Duration;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.github.rakshitsharma0402.dataorbit.execution.api.TaskHandler;
import io.github.rakshitsharma0402.dataorbit.execution.application.DefaultMaintenanceTasks;
import io.github.rakshitsharma0402.dataorbit.execution.infrastructure.JdbcTaskRepository;
import io.github.rakshitsharma0402.dataorbit.execution.infrastructure.MaintenanceTaskScheduler;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ApplicationRunId;

/**
 * Wires the {@code execution} module's v2 maintenance tasks. The task handlers come from the domains
 * that own the work (the catalog's {@code VERSION_PURGE}). The scheduler shares the V1 maintenance
 * settings: it runs every {@code dataorbit.maintenance.interval} once the application is ready, if
 * {@code dataorbit.maintenance.enabled}; tests call {@code runDue()} themselves.
 */
@Configuration(proxyBeanMethods = false)
class ExecutionConfiguration {

    @Bean
    DefaultMaintenanceTasks maintenanceTasks(JdbcClient jdbc, ObjectProvider<TaskHandler> handlers,
            ApplicationRunId applicationRunId, PlatformTransactionManager transactionManager, Clock clock) {
        return new DefaultMaintenanceTasks(new JdbcTaskRepository(jdbc), () -> handlers.orderedStream().toList(),
                applicationRunId, new TransactionTemplate(transactionManager), clock);
    }

    @Bean(destroyMethod = "close")
    MaintenanceTaskScheduler maintenanceTaskScheduler(DefaultMaintenanceTasks tasks,
            @Value("${dataorbit.maintenance.interval}") Duration interval) {
        return new MaintenanceTaskScheduler(tasks, interval);
    }

    @Bean
    TaskSchedulerStarter taskSchedulerStarter(MaintenanceTaskScheduler scheduler,
            @Value("${dataorbit.maintenance.enabled}") boolean enabled) {
        return new TaskSchedulerStarter(scheduler, enabled);
    }

    /** Starts the scheduler once the application is ready, if enabled. */
    record TaskSchedulerStarter(MaintenanceTaskScheduler scheduler, boolean enabled) {
        @EventListener(ApplicationReadyEvent.class)
        public void start() {
            if (enabled) {
                scheduler.start();
            }
        }
    }
}
