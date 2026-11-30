package io.github.rakshitsharma0402.dataorbit.app;

import java.io.IOException;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.github.rakshitsharma0402.dataorbit.configuration.StorageProperties;
import io.github.rakshitsharma0402.dataorbit.storage.api.StorageService;
import io.github.rakshitsharma0402.dataorbit.storage.local.LocalStorageService;

/**
 * Storage assembly (handbook chapter 05). The validated storage root from {@link StorageProperties}
 * is passed to the local adapter here; {@code storage-local} itself never reads configuration. Other
 * modules receive only the {@link StorageService} port.
 */
@Configuration(proxyBeanMethods = false)
class StorageConfiguration {

    @Bean
    StorageService storageService(StorageProperties storage) {
        try {
            return new LocalStorageService(storage.rootPath());
        } catch (IOException e) {
            throw new IllegalStateException("could not open the storage root", e);
        }
    }
}
