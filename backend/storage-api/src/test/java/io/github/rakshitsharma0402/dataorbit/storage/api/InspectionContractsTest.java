package io.github.rakshitsharma0402.dataorbit.storage.api;

import static io.github.rakshitsharma0402.dataorbit.storage.api.Fixtures.DATASET_ID;
import static io.github.rakshitsharma0402.dataorbit.storage.api.Fixtures.HOT;
import static io.github.rakshitsharma0402.dataorbit.storage.api.Fixtures.SHA256;
import static io.github.rakshitsharma0402.dataorbit.storage.api.Fixtures.STAGED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class InspectionContractsTest {

    @Test
    void hasExactlyTheFourApprovedConditions() {
        assertThat(ObjectCondition.values())
                .containsExactly(
                        ObjectCondition.FINALIZED,
                        ObjectCondition.TEMPORARY,
                        ObjectCondition.MISSING,
                        ObjectCondition.UNREADABLE);
    }

    @Test
    void requestCopiesTheExpectedObjects() {
        List<StorageReference> expected = new ArrayList<>(List.of(STAGED));
        StorageInspectionRequest request = new StorageInspectionRequest(DATASET_ID, expected);

        expected.add(HOT);

        assertThat(request.expectedObjects()).containsExactly(STAGED);
        assertThatThrownBy(() -> request.expectedObjects().add(HOT))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void requestAllowsDiscoveryOnly() {
        assertThat(new StorageInspectionRequest(DATASET_ID, List.of()).expectedObjects()).isEmpty();
    }

    @Test
    void requestRejectsMissingValuesAndNullElements() {
        assertThatThrownBy(() -> new StorageInspectionRequest(null, List.of())).hasMessage("datasetId");
        assertThatThrownBy(() -> new StorageInspectionRequest(DATASET_ID, null)).hasMessage("expectedObjects");
        assertThatThrownBy(() -> new StorageInspectionRequest(DATASET_ID, Arrays.asList(STAGED, null)))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void finalizedEvidenceMustBeFullyMeasured() {
        assertThat(new ObjectEvidence(STAGED, ObjectCondition.FINALIZED, 0L, SHA256, null).observedSha256())
                .isEqualTo(SHA256);

        assertThatThrownBy(() -> new ObjectEvidence(STAGED, ObjectCondition.FINALIZED, null, SHA256, null))
                .hasMessage("FINALIZED evidence must include observed size and SHA-256");
        assertThatThrownBy(() -> new ObjectEvidence(STAGED, ObjectCondition.FINALIZED, 0L, null, null))
                .hasMessage("FINALIZED evidence must include observed size and SHA-256");
    }

    @Test
    void missingEvidenceMustNotClaimMeasurements() {
        assertThat(new ObjectEvidence(STAGED, ObjectCondition.MISSING, null, null, null).observedSizeBytes()).isNull();

        assertThatThrownBy(() -> new ObjectEvidence(STAGED, ObjectCondition.MISSING, 0L, null, null))
                .hasMessage("MISSING evidence must not include observed size or SHA-256");
        assertThatThrownBy(() -> new ObjectEvidence(STAGED, ObjectCondition.MISSING, null, SHA256, null))
                .hasMessage("MISSING evidence must not include observed size or SHA-256");
    }

    @ParameterizedTest
    @EnumSource(value = ObjectCondition.class, names = {"TEMPORARY", "UNREADABLE"})
    void temporaryAndUnreadableEvidenceMayBePartlyMeasured(ObjectCondition condition) {
        assertThat(new ObjectEvidence(STAGED, condition, null, null, null).condition()).isEqualTo(condition);
        assertThat(new ObjectEvidence(STAGED, condition, 7L, null, null).observedSizeBytes()).isEqualTo(7L);
    }

    @Test
    void evidenceCarriesTheParsedUploadAttempt() {
        UUID attempt = UUID.fromString("5f1d2c3b-7e8a-4b9c-8d0e-1f2a3b4c5d6e");

        assertThat(new ObjectEvidence(STAGED, ObjectCondition.TEMPORARY, 3L, null, attempt).uploadAttemptId())
                .isEqualTo(attempt);
        assertThat(new ObjectEvidence(HOT, ObjectCondition.MISSING, null, null, null).uploadAttemptId()).isNull();
    }

    @Test
    void evidenceValidatesWhateverWasMeasured() {
        assertThatThrownBy(() -> new ObjectEvidence(null, ObjectCondition.MISSING, null, null, null))
                .hasMessage("reference");
        assertThatThrownBy(() -> new ObjectEvidence(STAGED, null, null, null, null)).hasMessage("condition");
        assertThatThrownBy(() -> new ObjectEvidence(STAGED, ObjectCondition.TEMPORARY, -1L, null, null))
                .hasMessage("observedSizeBytes must not be negative");
        assertThatThrownBy(() -> new ObjectEvidence(STAGED, ObjectCondition.TEMPORARY, null, "x", null))
                .hasMessage("observedSha256 must be 64 lowercase hexadecimal characters");
    }

    @Test
    void inspectionCopiesItsEvidence() {
        ObjectEvidence evidence = new ObjectEvidence(STAGED, ObjectCondition.TEMPORARY, 3L, null, null);
        List<ObjectEvidence> objects = new ArrayList<>(List.of(evidence));
        StorageInspection inspection = new StorageInspection(DATASET_ID, objects);

        objects.clear();

        assertThat(inspection.objects()).containsExactly(evidence);
        assertThatThrownBy(() -> new StorageInspection(null, List.of())).hasMessage("datasetId");
        assertThatThrownBy(() -> new StorageInspection(DATASET_ID, null)).hasMessage("objects");
        assertThatThrownBy(() -> new StorageInspection(DATASET_ID, Arrays.asList(evidence, null)))
                .isInstanceOf(NullPointerException.class);
    }
}
