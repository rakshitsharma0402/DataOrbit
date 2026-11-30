package io.github.rakshitsharma0402.dataorbit.ingestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.github.rakshitsharma0402.dataorbit.status.DatasetUpload;
import io.github.rakshitsharma0402.dataorbit.status.NewDataset;
import io.github.rakshitsharma0402.dataorbit.status.StagedUpload;
import io.github.rakshitsharma0402.dataorbit.status.UploadClaim;
import io.github.rakshitsharma0402.dataorbit.status.UploadCommands;

class DefaultIngestionServiceTest {

    private static final long MAX = 250_000_000;

    private final RecordingCommands commands = new RecordingCommands();
    private final IngestionService ingestion = new DefaultIngestionService(commands, new UploadPolicy(MAX));

    @Test
    void initializeReservesANewDatasetWithItsMetadata() {
        UploadInitializationResult result = ingestion.initialize(new UploadInitializationRequest("sales.csv", 15_000_000));

        assertThat(commands.created).containsExactly(new NewDataset(result.datasetId(), "sales.csv", 15_000_000));
    }

    @Test
    void everyInitializationGetsANewIdentity() {
        Set<UUID> ids = new HashSet<>();
        for (int i = 0; i < 100; i++) {
            ids.add(ingestion.initialize(new UploadInitializationRequest("a.csv", 1)).datasetId());
        }
        assertThat(ids).hasSize(100);
    }

    @Test
    void theDeclaredSizeMayReachTheMaximumButNotExceedIt() {
        ingestion.initialize(new UploadInitializationRequest("a.csv", MAX));
        ingestion.initialize(new UploadInitializationRequest("a.csv", 0));

        assertThatThrownBy(() -> ingestion.initialize(new UploadInitializationRequest("a.csv", MAX + 1)))
                .isInstanceOfSatisfying(UploadTooLargeException.class, e -> assertThat(e.maxBytes()).isEqualTo(MAX));
        assertThat(commands.created).hasSize(2);
    }

    @Test
    void theFilenameIsBoundedUntrustedMetadata() {
        assertThat(new UploadInitializationRequest("", 1).originalFilename()).isEmpty();
        assertThat(new UploadInitializationRequest("../../etc/passwd", 1).originalFilename()).isEqualTo("../../etc/passwd");
        assertThat(new UploadInitializationRequest("x".repeat(1024), 1).originalFilename()).hasSize(1024);
        assertThatIllegalArgumentException().isThrownBy(() -> new UploadInitializationRequest("x".repeat(1025), 1));
        assertThatIllegalArgumentException().isThrownBy(() -> new UploadInitializationRequest("a\nb.csv", 1));
        assertThatIllegalArgumentException().isThrownBy(() -> new UploadInitializationRequest("a\u0000.csv", 1));
        assertThatIllegalArgumentException().isThrownBy(() -> new UploadInitializationRequest("a\u009b.csv", 1));
        assertThatIllegalArgumentException().isThrownBy(() -> new UploadInitializationRequest("a.csv", -1));
        assertThatNullPointerException().isThrownBy(() -> new UploadInitializationRequest(null, 1));
    }

    @Test
    void thePolicyAndResultRejectInvalidValues() {
        assertThatIllegalArgumentException().isThrownBy(() -> new UploadPolicy(0));
        assertThatNullPointerException().isThrownBy(() -> new UploadInitializationResult(null));
        assertThatNullPointerException().isThrownBy(() -> new DefaultIngestionService(null, new UploadPolicy(1)));
        assertThatNullPointerException().isThrownBy(() -> new DefaultIngestionService(commands, null));
        assertThatNullPointerException().isThrownBy(() -> ingestion.initialize(null));
    }

    /** Records created datasets; nothing else is used by initialize. */
    private static final class RecordingCommands implements UploadCommands {
        final List<NewDataset> created = new ArrayList<>();

        @Override
        public void createInitialized(NewDataset dataset) {
            created.add(dataset);
        }

        @Override
        public void claim(UploadClaim claim) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void commitStaged(UploadClaim claim, StagedUpload staged) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void release(UploadClaim claim) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void markRecoveryRequired(UploadClaim claim) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<DatasetUpload> find(UUID datasetId) {
            throw new UnsupportedOperationException();
        }
    }
}
