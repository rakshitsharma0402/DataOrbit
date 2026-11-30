package io.github.rakshitsharma0402.dataorbit.status;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class UploadContractsTest {

    private static final UUID DATASET = UUID.fromString("0b7e3c1e-6a8f-4c2e-9d55-0f2a4a3f9b10");
    private static final UUID ATTEMPT = UUID.fromString("5f1d2c3b-7e8a-4b9c-8d0e-1f2a3b4c5d6e");
    private static final ObjectLocation LOCATION = new ObjectLocation("local", "staging/d/a.csv");
    private static final String SHA = "ab".repeat(32);

    @Test
    void uploadStatesAreTheHandbookFour() {
        assertThat(UploadState.values()).extracting(Enum::name)
                .containsExactly("INITIALIZED", "UPLOADING", "STAGED", "RECOVERY_REQUIRED");
    }

    @Test
    void objectLocationNeedsAProviderAndAKey() {
        assertThat(LOCATION.objectKey()).isEqualTo("staging/d/a.csv");
        assertThatIllegalArgumentException().isThrownBy(() -> new ObjectLocation(" ", "k"));
        assertThatIllegalArgumentException().isThrownBy(() -> new ObjectLocation("local", ""));
        assertThatNullPointerException().isThrownBy(() -> new ObjectLocation(null, "k"));
    }

    @Test
    void newDatasetBoundsTheUntrustedFilenameAndTheDeclaredSize() {
        assertThat(new NewDataset(DATASET, "", 0).originalFilename()).isEmpty();
        assertThat(new NewDataset(DATASET, "x".repeat(1024), 1).originalFilename()).hasSize(1024);
        assertThatIllegalArgumentException().isThrownBy(() -> new NewDataset(DATASET, "x".repeat(1025), 1));
        assertThatIllegalArgumentException().isThrownBy(() -> new NewDataset(DATASET, "a.csv", -1));
        assertThatNullPointerException().isThrownBy(() -> new NewDataset(null, "a.csv", 1));
        assertThatNullPointerException().isThrownBy(() -> new NewDataset(DATASET, null, 1));
    }

    @Test
    void aClaimNamesDatasetAttemptAndOwner() {
        ApplicationRunId run = ApplicationRunId.random();

        assertThat(new UploadClaim(DATASET, ATTEMPT, run).owner()).isEqualTo(run);
        assertThatNullPointerException().isThrownBy(() -> new UploadClaim(null, ATTEMPT, run));
        assertThatNullPointerException().isThrownBy(() -> new UploadClaim(DATASET, null, run));
        assertThatNullPointerException().isThrownBy(() -> new UploadClaim(DATASET, ATTEMPT, null));
    }

    @Test
    void stagedFactsAreChecked() {
        assertThat(new StagedUpload(LOCATION, "a.csv", 0, SHA).sha256()).isEqualTo(SHA);
        assertThatIllegalArgumentException().isThrownBy(() -> new StagedUpload(LOCATION, " ", 1, SHA));
        assertThatIllegalArgumentException().isThrownBy(() -> new StagedUpload(LOCATION, "a.csv", -1, SHA));
        assertThatIllegalArgumentException().isThrownBy(() -> new StagedUpload(LOCATION, "a.csv", 1, SHA.toUpperCase()));
        assertThatIllegalArgumentException().isThrownBy(() -> new StagedUpload(LOCATION, "a.csv", 1, SHA.substring(2)));
        assertThatNullPointerException().isThrownBy(() -> new StagedUpload(null, "a.csv", 1, SHA));
    }

    @Test
    void aDatasetUploadNeedsItsIdentityStateAndTimes() {
        Instant now = Instant.parse("2026-12-01T10:00:00Z");

        assertThat(new DatasetUpload(DATASET, "a.csv", 1, UploadState.INITIALIZED, null, null, null, now, now).state())
                .isEqualTo(UploadState.INITIALIZED);
        assertThatNullPointerException()
                .isThrownBy(() -> new DatasetUpload(DATASET, "a.csv", 1, null, null, null, null, now, now));
    }

    @Test
    void outcomesNameTheDatasetOnly() {
        assertThat(new DatasetNotFoundException(DATASET).datasetId()).isEqualTo(DATASET);
        assertThat(new UploadConflictException(DATASET)).hasMessageContaining(DATASET.toString());
    }
}
