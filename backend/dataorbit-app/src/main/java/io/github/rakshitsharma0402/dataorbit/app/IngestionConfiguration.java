package io.github.rakshitsharma0402.dataorbit.app;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.github.rakshitsharma0402.dataorbit.configuration.UploadProperties;
import io.github.rakshitsharma0402.dataorbit.ingestion.DefaultIngestionService;
import io.github.rakshitsharma0402.dataorbit.ingestion.IngestionService;
import io.github.rakshitsharma0402.dataorbit.ingestion.UploadPolicy;
import io.github.rakshitsharma0402.dataorbit.status.UploadCommands;

/** Ingestion assembly: its policy from the validated settings, its persistence port from the adapters. */
@Configuration(proxyBeanMethods = false)
class IngestionConfiguration {

    @Bean
    UploadPolicy uploadPolicy(UploadProperties settings) {
        return new UploadPolicy(settings.maxBytes());
    }

    @Bean
    IngestionService ingestionService(UploadCommands uploadCommands, UploadPolicy uploadPolicy) {
        return new DefaultIngestionService(uploadCommands, uploadPolicy);
    }
}
