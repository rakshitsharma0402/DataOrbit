package io.github.rakshitsharma0402.dataorbit.app;

import java.time.Clock;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.context.event.EventListener;

import io.github.rakshitsharma0402.dataorbit.status.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.status.MaintenanceCommands;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import io.github.rakshitsharma0402.dataorbit.workflow.DefaultMaintenanceService;
import io.github.rakshitsharma0402.dataorbit.workflow.MaintenanceService;

/**
 * Maintenance assembly (handbook chapter 13). The scheduler starts when the application is ready,
 * which is after migrations, runtime ownership and the policy revision. {@code
 * dataorbit.maintenance.enabled=false} leaves it stopped (the test default); the service can still
 * be run directly.
 */
@Configuration(proxyBeanMethods = false)
class MaintenanceConfiguration {

    @Bean
    @DependsOn("startupReconciliation")
    MaintenanceService maintenanceService(MaintenanceCommands maintenanceCommands, StorageService storageService,
            ApplicationRunId applicationRunId, Clock clock) {
        return new DefaultMaintenanceService(maintenanceCommands, storageService, applicationRunId, clock);
    }

    @Bean
    MaintenanceScheduler maintenanceScheduler(MaintenanceService maintenanceService,
            @Value("${dataorbit.maintenance.interval}") Duration interval) {
        return new MaintenanceScheduler(maintenanceService, interval);
    }

    @Bean
    MaintenanceStarter maintenanceStarter(MaintenanceScheduler scheduler,
            @Value("${dataorbit.maintenance.enabled}") boolean enabled) {
        return new MaintenanceStarter(scheduler, enabled);
    }

    /** Starts the scheduler once the application is ready, if enabled. */
    record MaintenanceStarter(MaintenanceScheduler scheduler, boolean enabled) {
        @EventListener(ApplicationReadyEvent.class)
        public void start() {
            if (enabled) {
                scheduler.start();
            }
        }
    }
}
