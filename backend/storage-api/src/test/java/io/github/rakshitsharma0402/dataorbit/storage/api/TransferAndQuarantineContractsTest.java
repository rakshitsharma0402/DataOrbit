package io.github.rakshitsharma0402.dataorbit.storage.api;

import static io.github.rakshitsharma0402.dataorbit.storage.api.Fixtures.DATASET_ID;
import static io.github.rakshitsharma0402.dataorbit.storage.api.Fixtures.HOT;
import static io.github.rakshitsharma0402.dataorbit.storage.api.Fixtures.QUARANTINED;
import static io.github.rakshitsharma0402.dataorbit.storage.api.Fixtures.SHA256;
import static io.github.rakshitsharma0402.dataorbit.storage.api.Fixtures.STAGED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class TransferAndQuarantineContractsTest {

    private static final String BAD_SHA = "not-a-checksum";

    @Test
    void transferRequestNamesSourceTierAndExpectedChecksum() {
        VerifiedTransferRequest request = new VerifiedTransferRequest(DATASET_ID, STAGED, StorageTier.WARM, SHA256);

        assertThat(request.sourceReference()).isEqualTo(STAGED);
        assertThat(request.destinationTier()).isEqualTo(StorageTier.WARM);
        assertThat(request.expectedSha256()).isEqualTo(SHA256);
    }

    @Test
    void transferRequestRejectsMissingOrInvalidValues() {
        assertThatThrownBy(() -> new VerifiedTransferRequest(null, STAGED, StorageTier.HOT, SHA256))
                .hasMessage("datasetId");
        assertThatThrownBy(() -> new VerifiedTransferRequest(DATASET_ID, null, StorageTier.HOT, SHA256))
                .hasMessage("sourceReference");
        assertThatThrownBy(() -> new VerifiedTransferRequest(DATASET_ID, STAGED, null, SHA256))
                .hasMessage("destinationTier");
        assertThatThrownBy(() -> new VerifiedTransferRequest(DATASET_ID, STAGED, StorageTier.HOT, BAD_SHA))
                .hasMessage("expectedSha256 must be 64 lowercase hexadecimal characters");
    }

    @Test
    void transferResultRejectsMissingOrInvalidEvidence() {
        assertThat(new VerifiedTransferResult(HOT, StorageTier.HOT, 0, SHA256).tier()).isEqualTo(StorageTier.HOT);

        assertThatThrownBy(() -> new VerifiedTransferResult(null, StorageTier.HOT, 0, SHA256))
                .hasMessage("destinationReference");
        assertThatThrownBy(() -> new VerifiedTransferResult(HOT, null, 0, SHA256)).hasMessage("tier");
        assertThatThrownBy(() -> new VerifiedTransferResult(HOT, StorageTier.HOT, -1, SHA256))
                .hasMessage("sizeBytes must not be negative");
        assertThatThrownBy(() -> new VerifiedTransferResult(HOT, StorageTier.HOT, 0, BAD_SHA))
                .hasMessage("sha256Checksum must be 64 lowercase hexadecimal characters");
    }

    @Test
    void quarantineRequestRejectsMissingOrInvalidValues() {
        assertThat(new QuarantineRequest(DATASET_ID, STAGED, SHA256).sourceReference()).isEqualTo(STAGED);

        assertThatThrownBy(() -> new QuarantineRequest(null, STAGED, SHA256)).hasMessage("datasetId");
        assertThatThrownBy(() -> new QuarantineRequest(DATASET_ID, null, SHA256)).hasMessage("sourceReference");
        assertThatThrownBy(() -> new QuarantineRequest(DATASET_ID, STAGED, null)).hasMessage("expectedSha256");
        assertThatThrownBy(() -> new QuarantineRequest(DATASET_ID, STAGED, BAD_SHA))
                .hasMessage("expectedSha256 must be 64 lowercase hexadecimal characters");
    }

    @Test
    void quarantineResultRejectsMissingOrInvalidEvidence() {
        assertThat(new QuarantineResult(QUARANTINED, 12, SHA256).sizeBytes()).isEqualTo(12);

        assertThatThrownBy(() -> new QuarantineResult(null, 0, SHA256)).hasMessage("reference");
        assertThatThrownBy(() -> new QuarantineResult(QUARANTINED, -1, SHA256))
                .hasMessage("sizeBytes must not be negative");
        assertThatThrownBy(() -> new QuarantineResult(QUARANTINED, 0, BAD_SHA))
                .hasMessage("sha256Checksum must be 64 lowercase hexadecimal characters");
    }
}
