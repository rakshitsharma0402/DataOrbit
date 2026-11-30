package io.github.rakshitsharma0402.dataorbit.classification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import io.github.rakshitsharma0402.dataorbit.storage.api.StorageTier;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ClassificationContractsTest {

    private static final UUID DATASET = UUID.fromString("0b7e3c1e-6a8f-4c2e-9d55-0f2a4a3f9b10");
    private static final ClassificationPolicy POLICY = ClassificationPolicy.DEFAULTS;

    @Test
    void cls02_aRequestNeedsADatasetIdAndANonNegativeSize() {
        assertThat(new ClassificationRequest(DATASET, 0).sizeBytes()).isZero();
        assertThatNullPointerException().isThrownBy(() -> new ClassificationRequest(null, 1));
        assertThatIllegalArgumentException().isThrownBy(() -> new ClassificationRequest(DATASET, -1));
        assertThatIllegalArgumentException().isThrownBy(() -> new ClassificationRequest(DATASET, Long.MIN_VALUE));
    }

    @Test
    void aResultCarriesItsDecision() {
        ClassificationResult result = new ClassificationResult(DATASET, 10_000_001, StorageTier.WARM, POLICY);

        assertThat(result.datasetId()).isEqualTo(DATASET);
        assertThat(result.sizeBytes()).isEqualTo(10_000_001);
        assertThat(result.tier()).isEqualTo(StorageTier.WARM);
        assertThat(result.policy()).isEqualTo(POLICY);
    }

    @Test
    void aResultCannotContradictItsSizeAndPolicy() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ClassificationResult(DATASET, 10_000_001, StorageTier.HOT, POLICY));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ClassificationResult(DATASET, 10_000_000, StorageTier.WARM, POLICY));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ClassificationResult(DATASET, 100_000_001, StorageTier.WARM, POLICY));
    }

    @Test
    void cls02_aResultRejectsNullsAndANegativeSize() {
        assertThatNullPointerException().isThrownBy(() -> new ClassificationResult(null, 1, StorageTier.HOT, POLICY));
        assertThatNullPointerException().isThrownBy(() -> new ClassificationResult(DATASET, 1, null, POLICY));
        assertThatNullPointerException().isThrownBy(() -> new ClassificationResult(DATASET, 1, StorageTier.HOT, null));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ClassificationResult(DATASET, -1, StorageTier.HOT, POLICY));
    }
}
