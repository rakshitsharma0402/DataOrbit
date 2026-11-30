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
        assertThat(new ObjectEvidence(STAGED, ObjectCondition.FINALIZED, 0L, SHA256).observedSha256())
                .isEqualTo(SHA256);

        assertThatThrownBy(() -> new ObjectEvidence(STAGED, ObjectCondition.FINALIZED, null, SHA256))
                .hasMessage("FINALIZED evidence must include observed size and SHA-256");
        assertThatThrownBy(() -> new ObjectEvidence(STAGED, ObjectCondition.FINALIZED, 0L, null))
                .hasMessage("FINALIZED evidence must include observed size and SHA-256");
    }

    @Test
    void missingEvidenceMustNotClaimMeasurements() {
        assertThat(new ObjectEvidence(STAGED, ObjectCondition.MISSING, null, null).observedSizeBytes()).isNull();

        assertThatThrownBy(() -> new ObjectEvidence(STAGED, ObjectCondition.MISSING, 0L, null))
                .hasMessage("MISSING evidence must not include observed size or SHA-256");
        assertThatThrownBy(() -> new ObjectEvidence(STAGED, ObjectCondition.MISSING, null, SHA256))
                .hasMessage("MISSING evidence must not include observed size or SHA-256");
    }

    @ParameterizedTest
    @EnumSource(value = ObjectCondition.class, names = {"TEMPORARY", "UNREADABLE"})
    void temporaryAndUnreadableEvidenceMayBePartlyMeasured(ObjectCondition condition) {
        assertThat(new ObjectEvidence(STAGED, condition, null, null).condition()).isEqualTo(condition);
        assertThat(new ObjectEvidence(STAGED, condition, 7L, null).observedSizeBytes()).isEqualTo(7L);
    }

    @Test
    void evidenceValidatesWhateverWasMeasured() {
        assertThatThrownBy(() -> new ObjectEvidence(null, ObjectCondition.MISSING, null, null))
                .hasMessage("reference");
        assertThatThrownBy(() -> new ObjectEvidence(STAGED, null, null, null)).hasMessage("condition");
        assertThatThrownBy(() -> new ObjectEvidence(STAGED, ObjectCondition.TEMPORARY, -1L, null))
                .hasMessage("observedSizeBytes must not be negative");
        assertThatThrownBy(() -> new ObjectEvidence(STAGED, ObjectCondition.TEMPORARY, null, "x"))
                .hasMessage("observedSha256 must be 64 lowercase hexadecimal characters");
    }

    @Test
    void inspectionCopiesItsEvidence() {
        ObjectEvidence evidence = new ObjectEvidence(STAGED, ObjectCondition.TEMPORARY, 3L, null);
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
