package io.github.rakshitsharma0402.dataorbit.storage.api;

import static io.github.rakshitsharma0402.dataorbit.storage.api.Fixtures.DATASET_ID;
import static io.github.rakshitsharma0402.dataorbit.storage.api.Fixtures.HOT;
import static io.github.rakshitsharma0402.dataorbit.storage.api.Fixtures.QUARANTINED;
import static io.github.rakshitsharma0402.dataorbit.storage.api.Fixtures.SHA256;
import static io.github.rakshitsharma0402.dataorbit.storage.api.Fixtures.STAGED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class CleanupContractsTest {

    @Test
    void stagingCleanupNamesTheStagedObjectItsRetainedCopyAndTheirChecksum() {
        StagingCleanupRequest request = new StagingCleanupRequest(DATASET_ID, STAGED, HOT, SHA256);

        assertThat(request.stagedReference()).isEqualTo(STAGED);
        assertThat(request.retainedReference()).isEqualTo(HOT);
    }

    @Test
    void stagingCleanupRefusesToTreatTheStagedObjectAsItsOwnRetainedCopy() {
        StorageReference sameObject = new StorageReference(STAGED.provider(), STAGED.objectKey());

        assertThatThrownBy(() -> new StagingCleanupRequest(DATASET_ID, STAGED, sameObject, SHA256))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("retainedReference must differ from stagedReference");
    }

    @Test
    void stagingCleanupRequiresEveryPieceOfEvidence() {
        assertThatThrownBy(() -> new StagingCleanupRequest(null, STAGED, HOT, SHA256)).hasMessage("datasetId");
        assertThatThrownBy(() -> new StagingCleanupRequest(DATASET_ID, null, HOT, SHA256))
                .hasMessage("stagedReference");
        assertThatThrownBy(() -> new StagingCleanupRequest(DATASET_ID, STAGED, null, SHA256))
                .hasMessage("retainedReference");
        assertThatThrownBy(() -> new StagingCleanupRequest(DATASET_ID, STAGED, HOT, null))
                .hasMessage("expectedSha256");
        assertThatThrownBy(() -> new StagingCleanupRequest(DATASET_ID, STAGED, HOT, "x"))
                .hasMessage("expectedSha256 must be 64 lowercase hexadecimal characters");
    }

    @Test
    void quarantineRemovalRequiresTheExactObjectAndItsChecksum() {
        assertThat(new QuarantineRemovalRequest(DATASET_ID, QUARANTINED, SHA256).quarantineReference())
                .isEqualTo(QUARANTINED);

        assertThatThrownBy(() -> new QuarantineRemovalRequest(null, QUARANTINED, SHA256)).hasMessage("datasetId");
        assertThatThrownBy(() -> new QuarantineRemovalRequest(DATASET_ID, null, SHA256))
                .hasMessage("quarantineReference");
        assertThatThrownBy(() -> new QuarantineRemovalRequest(DATASET_ID, QUARANTINED, "x"))
                .hasMessage("expectedSha256 must be 64 lowercase hexadecimal characters");
    }

    @Test
    void cleanupHasExactlyTwoOutcomes() {
        assertThat(CleanupResult.values()).containsExactly(CleanupResult.REMOVED, CleanupResult.ALREADY_ABSENT);
    }
}
