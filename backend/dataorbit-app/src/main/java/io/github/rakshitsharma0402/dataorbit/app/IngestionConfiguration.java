package io.github.rakshitsharma0402.dataorbit.app;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.github.rakshitsharma0402.dataorbit.configuration.UploadProperties;
import io.github.rakshitsharma0402.dataorbit.ingestion.DefaultIngestionService;
import io.github.rakshitsharma0402.dataorbit.ingestion.IngestionService;
import io.github.rakshitsharma0402.dataorbit.ingestion.UploadPolicy;
import io.github.rakshitsharma0402.dataorbit.status.ApplicationRunId;
import io.github.rakshitsharma0402.dataorbit.status.UploadCommands;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;

/** Ingestion assembly: its policy from the validated settings, its persistence port from the adapters. */
@Configuration(proxyBeanMethods = false)
class IngestionConfiguration {

    @Bean
    UploadPolicy uploadPolicy(UploadProperties settings) {
        return new UploadPolicy(settings.maxBytes());
    }

    @Bean
    IngestionService ingestionService(UploadCommands uploadCommands, StorageService storageService,
            UploadPolicy uploadPolicy, ApplicationRunId applicationRunId) {
        return new DefaultIngestionService(uploadCommands, storageService, uploadPolicy, applicationRunId);
    }
}
