package io.github.rakshitsharma0402.dataorbit.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;

import io.github.rakshitsharma0402.dataorbit.ingestion.IngestionService;
import io.github.rakshitsharma0402.dataorbit.ingestion.UploadInitializationRequest;
import io.github.rakshitsharma0402.dataorbit.ingestion.UploadPolicy;
import io.github.rakshitsharma0402.dataorbit.status.UploadCommands;
import io.github.rakshitsharma0402.dataorbit.status.UploadState;

/** The assembled Ingestion service reaches PostgreSQL through the upload commands. */
class IngestionWiringTest {

    @Test
    void initializeThroughTheApplicationCreatesTheDataset() throws Exception {
        try (TemporarySchema schema = TemporarySchema.create();
                ConfigurableApplicationContext app = TestApplication.start(schema.flywaySettings())) {
            assertThat(app.getBean(UploadPolicy.class)).isEqualTo(new UploadPolicy(250_000_000));

            UUID id = app.getBean(IngestionService.class)
                    .initialize(new UploadInitializationRequest("sales.csv", 42))
                    .datasetId();

            assertThat(app.getBean(UploadCommands.class).find(id))
                    .hasValueSatisfying(upload -> assertThat(upload.state()).isEqualTo(UploadState.INITIALIZED));
        }
    }
}
