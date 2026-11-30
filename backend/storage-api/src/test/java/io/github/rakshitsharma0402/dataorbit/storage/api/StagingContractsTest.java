package io.github.rakshitsharma0402.dataorbit.storage.api;

import static io.github.rakshitsharma0402.dataorbit.storage.api.Fixtures.ATTEMPT_ID;
import static io.github.rakshitsharma0402.dataorbit.storage.api.Fixtures.DATASET_ID;
import static io.github.rakshitsharma0402.dataorbit.storage.api.Fixtures.SHA256;
import static io.github.rakshitsharma0402.dataorbit.storage.api.Fixtures.STAGED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class StagingContractsTest {

    @Test
    void stagingRequestCarriesTheAttemptThatOwnsTheObject() {
        StagingRequest request = new StagingRequest(DATASET_ID, ATTEMPT_ID, "sales.csv", 250_000_000L);

        assertThat(request.uploadAttemptId()).isEqualTo(ATTEMPT_ID);
        assertThat(request.maximumAllowedBytes()).isEqualTo(250_000_000L);
    }

    @Test
    void stagingRequestAllowsABlankOriginalFilenameBecauseItIsOnlyMetadata() {
        assertThat(new StagingRequest(DATASET_ID, ATTEMPT_ID, "", 1).originalFilename()).isEmpty();
    }

    @Test
    void stagingRequestRejectsMissingIdentityAndANonPositiveCap() {
        assertThatThrownBy(() -> new StagingRequest(null, ATTEMPT_ID, "a.csv", 1)).hasMessage("datasetId");
        assertThatThrownBy(() -> new StagingRequest(DATASET_ID, null, "a.csv", 1)).hasMessage("uploadAttemptId");
        assertThatThrownBy(() -> new StagingRequest(DATASET_ID, ATTEMPT_ID, null, 1)).hasMessage("originalFilename");
        assertThatThrownBy(() -> new StagingRequest(DATASET_ID, ATTEMPT_ID, "a.csv", 0))
                .hasMessage("maximumAllowedBytes must be positive");
        assertThatThrownBy(() -> new StagingRequest(DATASET_ID, ATTEMPT_ID, "a.csv", -1))
                .hasMessage("maximumAllowedBytes must be positive");
    }

    @Test
    void stagingResultAcceptsAnEmptyObject() {
        StagingResult result = new StagingResult(DATASET_ID, STAGED, "sales.csv", 0, SHA256);

        assertThat(result.sizeBytes()).isZero();
        assertThat(result.reference()).isEqualTo(STAGED);
    }

    @Test
    void stagingResultRejectsMissingOrInvalidEvidence() {
        assertThatThrownBy(() -> new StagingResult(null, STAGED, "a.csv", 0, SHA256)).hasMessage("datasetId");
        assertThatThrownBy(() -> new StagingResult(DATASET_ID, null, "a.csv", 0, SHA256)).hasMessage("reference");
        assertThatThrownBy(() -> new StagingResult(DATASET_ID, STAGED, " ", 0, SHA256))
                .hasMessage("safeFilename must not be blank");
        assertThatThrownBy(() -> new StagingResult(DATASET_ID, STAGED, "a.csv", -1, SHA256))
                .hasMessage("sizeBytes must not be negative");
        assertThatThrownBy(() -> new StagingResult(DATASET_ID, STAGED, "a.csv", 0, "abc"))
                .hasMessage("sha256Checksum must be 64 lowercase hexadecimal characters");
    }
}
