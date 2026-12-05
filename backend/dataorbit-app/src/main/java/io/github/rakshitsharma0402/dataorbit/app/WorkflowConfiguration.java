package io.github.rakshitsharma0402.dataorbit.app;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;

import io.github.rakshitsharma0402.dataorbit.classification.ClassificationPolicy;
import io.github.rakshitsharma0402.dataorbit.classification.DatasetClassifier;
import io.github.rakshitsharma0402.dataorbit.classification.ThresholdDatasetClassifier;
import io.github.rakshitsharma0402.dataorbit.configuration.PolicyRevision;
import io.github.rakshitsharma0402.dataorbit.status.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.status.JobCommands;
import io.github.rakshitsharma0402.dataorbit.status.UploadCommands;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import io.github.rakshitsharma0402.dataorbit.validation.CsvValidationPolicy;
import io.github.rakshitsharma0402.dataorbit.validation.FileValidator;
import io.github.rakshitsharma0402.dataorbit.validation.csv.StrictCsvFileValidator;
import io.github.rakshitsharma0402.dataorbit.workflow.DefaultWorkflowService;
import io.github.rakshitsharma0402.dataorbit.workflow.WorkflowService;

/**
 * Workflow assembly: the validator and classifier with their immutable startup policies, and the
 * recorded policy revision whose ID every job stores as provenance (handbook chapters 09 and 14).
 */
@Configuration(proxyBeanMethods = false)
class WorkflowConfiguration {

    @Bean
    FileValidator fileValidator(StorageService storageService, CsvValidationPolicy csvValidationPolicy) {
        return new StrictCsvFileValidator(storageService, csvValidationPolicy);
    }

    @Bean
    DatasetClassifier datasetClassifier(ClassificationPolicy classificationPolicy) {
        return new ThresholdDatasetClassifier(classificationPolicy);
    }

    @Bean
    @DependsOn("startupReconciliation")
    WorkflowService workflowService(UploadCommands uploadCommands, JobCommands jobCommands, FileValidator fileValidator,
            DatasetClassifier datasetClassifier, StorageService storageService, ApplicationRunId applicationRunId,
            PolicyRevision effectivePolicyRevision) {
        return new DefaultWorkflowService(uploadCommands, jobCommands, fileValidator, datasetClassifier, storageService,
                applicationRunId, effectivePolicyRevision.policyId());
    }
}
