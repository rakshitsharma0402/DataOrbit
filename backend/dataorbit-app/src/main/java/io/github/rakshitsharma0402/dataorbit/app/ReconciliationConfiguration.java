package io.github.rakshitsharma0402.dataorbit.app;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.github.rakshitsharma0402.dataorbit.status.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.status.JobCommands;
import io.github.rakshitsharma0402.dataorbit.status.StatusQueries;
import io.github.rakshitsharma0402.dataorbit.status.UploadCommands;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import io.github.rakshitsharma0402.dataorbit.workflow.DefaultReconciliationService;
import io.github.rakshitsharma0402.dataorbit.workflow.ReconciliationReport;
import io.github.rakshitsharma0402.dataorbit.workflow.ReconciliationService;

/**
 * Startup reconciliation (handbook chapters 17 and 18). The {@link StartupReconciliation} bean runs
 * it once while the context starts: after runtime ownership, because it needs the {@link
 * ApplicationRunId}, and before the web server accepts requests, because Spring creates singleton
 * beans first. The workflow and maintenance beans depend on it, so neither Execute, retry nor
 * maintenance can run until it has finished. If it fails, startup fails.
 */
@Configuration(proxyBeanMethods = false)
class ReconciliationConfiguration {

    private static final Logger LOG = LoggerFactory.getLogger(ReconciliationConfiguration.class);

    @Bean
    ReconciliationService reconciliationService(UploadCommands uploadCommands, JobCommands jobCommands,
            StatusQueries statusQueries, StorageService storageService, ApplicationRunId applicationRunId) {
        return new DefaultReconciliationService(
                uploadCommands, jobCommands, statusQueries, storageService, applicationRunId);
    }

    @Bean
    StartupReconciliation startupReconciliation(ReconciliationService reconciliationService) {
        ReconciliationReport report = reconciliationService.reconcile();
        if (report.total() > 0) {
            LOG.info("Startup reconciliation: {} uploads marked for recovery, {} jobs failed, {} recovered,"
                    + " {} blocked for review, {} conflicts", report.uploadsMarked(), report.jobsFailed(),
                    report.jobsRecovered(), report.jobsBlocked(), report.conflicts());
        }
        return new StartupReconciliation(report);
    }

    /** Proof that startup reconciliation has run, and what it did. */
    record StartupReconciliation(ReconciliationReport report) {}
}
