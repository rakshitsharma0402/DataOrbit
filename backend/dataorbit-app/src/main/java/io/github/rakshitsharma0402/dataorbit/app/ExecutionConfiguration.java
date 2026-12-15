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

import io.github.rakshitsharma0402.dataorbit.execution.api.JobHandler;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobKind;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobProgressListener;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobSettings;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskHandler;
import io.github.rakshitsharma0402.dataorbit.execution.application.JobEngine;
import io.github.rakshitsharma0402.dataorbit.execution.application.JobService;
import io.github.rakshitsharma0402.dataorbit.execution.infrastructure.EmbeddedJobExecutor;
import io.github.rakshitsharma0402.dataorbit.execution.infrastructure.JdbcJobRepository;
import io.github.rakshitsharma0402.dataorbit.configuration.InvalidStartupSettingException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessControl;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.execution.application.DefaultMaintenanceTasks;
import io.github.rakshitsharma0402.dataorbit.execution.infrastructure.JdbcTaskRepository;
import io.github.rakshitsharma0402.dataorbit.execution.infrastructure.MaintenanceTaskScheduler;
import io.github.rakshitsharma0402.dataorbit.execution.infrastructure.JdbcScheduleRepository;
import io.github.rakshitsharma0402.dataorbit.execution.infrastructure.ScheduleTicker;
import io.github.rakshitsharma0402.dataorbit.execution.application.ScheduleService;
import io.github.rakshitsharma0402.dataorbit.execution.api.ScheduleHandler;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ApplicationRunId;

/**
 * Wires the {@code execution} module: durable jobs with the embedded executor (specification 04) and
 * the v2 maintenance tasks. The job handlers come from the domains that own the work (ingestion in
 * M3). The executor starts once the application is ready if {@code dataorbit.jobs.enabled} (default
 * true), with {@code dataorbit.jobs.concurrency} (default 2) attempts at a time; attempts of
 * {@code INGESTION} jobs time out after {@code dataorbit.jobs.ingestion.timeout} (default 1 hour).
 *
 * <p>The v2 maintenance tasks: The task handlers come from the domains
 * that own the work (the catalog's {@code VERSION_PURGE}). The scheduler shares the V1 maintenance
 * settings: it runs every {@code dataorbit.execution.maintenance.interval} once the application is ready, if
 * {@code dataorbit.execution.maintenance.enabled}; tests call {@code runDue()} themselves.
 */
@Configuration(proxyBeanMethods = false)
class ExecutionConfiguration {

    @Bean
    JobSettings jobSettings(@Value("${dataorbit.jobs.concurrency:2}") int concurrency,
            @Value("${dataorbit.jobs.poll-interval:500ms}") Duration pollInterval,
            @Value("${dataorbit.jobs.ingestion.timeout:1h}") Duration ingestionTimeout,
            @Value("${dataorbit.jobs.ingestion.max-attempts:3}") int ingestionAttempts) {
        JobSettings defaults = JobSettings.defaults();
        try {
            return new JobSettings(defaults.maxAttempts(), defaults.timeouts(), concurrency, pollInterval)
                    .withTimeout(JobKind.INGESTION, ingestionTimeout)
                    .withMaxAttempts(JobKind.INGESTION, ingestionAttempts);
        } catch (IllegalArgumentException e) {
            throw new InvalidStartupSettingException("dataorbit.jobs", e.getMessage());
        }
    }

    @Bean
    JobEngine jobEngine(JdbcClient jdbc, DomainEventPublisher events, ObjectProvider<JobHandler> handlers,
            ApplicationRunId applicationRunId, PlatformTransactionManager transactionManager, Clock clock,
            JobSettings settings, ObjectProvider<JobProgressListener> progress) {
        return new JobEngine(new JdbcJobRepository(jdbc), events, () -> handlers.orderedStream().toList(),
                applicationRunId, new TransactionTemplate(transactionManager), clock, settings,
                () -> progress.getIfAvailable(() -> JobProgressListener.NONE));
    }

    @Bean(destroyMethod = "close")
    EmbeddedJobExecutor embeddedJobExecutor(JobEngine engine, JobSettings settings) {
        return new EmbeddedJobExecutor(engine, settings.concurrency(), settings.pollInterval());
    }

    /** Job commands and queries; a created job wakes the executor after its transaction commits. */
    @Bean
    JobService jobService(JdbcClient jdbc, JobEngine engine, AccessControl access,
            PlatformTransactionManager transactionManager, Clock clock, ObjectProvider<EmbeddedJobExecutor> executor) {
        return new JobService(new JdbcJobRepository(jdbc), engine, access, new TransactionTemplate(transactionManager),
                clock, job -> executor.ifAvailable(EmbeddedJobExecutor::wake));
    }

    @Bean
    JobExecutorStarter jobExecutorStarter(EmbeddedJobExecutor executor,
            @Value("${dataorbit.jobs.enabled:true}") boolean enabled) {
        return new JobExecutorStarter(executor, enabled);
    }

    /** Starts the job executor once the application is ready, if enabled. */
    record JobExecutorStarter(EmbeddedJobExecutor executor, boolean enabled) {
        @EventListener(ApplicationReadyEvent.class)
        public void start() {
            if (enabled) {
                executor.start();
            }
        }
    }

    @Bean
    DefaultMaintenanceTasks maintenanceTasks(JdbcClient jdbc, ObjectProvider<TaskHandler> handlers,
            ApplicationRunId applicationRunId, PlatformTransactionManager transactionManager, Clock clock,
            DomainEventPublisher events, AccessControl access) {
        return new DefaultMaintenanceTasks(new JdbcTaskRepository(jdbc), () -> handlers.orderedStream().toList(),
                applicationRunId, new TransactionTemplate(transactionManager), clock, events, access);
    }

    @Bean(destroyMethod = "close")
    MaintenanceTaskScheduler maintenanceTaskScheduler(DefaultMaintenanceTasks tasks,
            @Value("${dataorbit.execution.maintenance.interval}") Duration interval) {
        return new MaintenanceTaskScheduler(tasks, interval);
    }

    @Bean
    TaskSchedulerStarter taskSchedulerStarter(MaintenanceTaskScheduler scheduler,
            @Value("${dataorbit.execution.maintenance.enabled}") boolean enabled) {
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

    /** Schedules (#116): the handler of each job kind comes from the domain that owns the kind. */
    @Bean
    ScheduleService scheduleService(JdbcClient jdbc, ObjectProvider<ScheduleHandler> handlers,
            PlatformTransactionManager transactionManager, Clock clock) {
        return new ScheduleService(new JdbcScheduleRepository(jdbc), () -> handlers.orderedStream().toList(),
                new TransactionTemplate(transactionManager), clock);
    }

    @Bean(destroyMethod = "close")
    ScheduleTicker scheduleTicker(ScheduleService schedules,
            @Value("${dataorbit.schedules.interval:15s}") Duration interval) {
        try {
            return new ScheduleTicker(schedules, interval);
        } catch (IllegalArgumentException e) {
            throw new InvalidStartupSettingException("dataorbit.schedules.interval", e.getMessage());
        }
    }

    @Bean
    ScheduleTickerStarter scheduleTickerStarter(ScheduleTicker ticker,
            @Value("${dataorbit.jobs.enabled:true}") boolean enabled) {
        return new ScheduleTickerStarter(ticker, enabled);
    }

    /** Fires schedules once the application is ready, when jobs run at all. */
    record ScheduleTickerStarter(ScheduleTicker ticker, boolean enabled) {
        @EventListener(ApplicationReadyEvent.class)
        public void start() {
            if (enabled) {
                ticker.start();
            }
        }
    }
}
