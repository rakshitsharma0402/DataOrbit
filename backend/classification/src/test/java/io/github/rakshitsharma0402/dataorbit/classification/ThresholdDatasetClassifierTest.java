package io.github.rakshitsharma0402.dataorbit.classification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import io.github.rakshitsharma0402.dataorbit.storage.api.StorageTier;
import java.lang.reflect.Constructor;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ThresholdDatasetClassifierTest {

    private static final UUID DATASET = UUID.fromString("0b7e3c1e-6a8f-4c2e-9d55-0f2a4a3f9b10");
    private final DatasetClassifier classifier = new ThresholdDatasetClassifier(ClassificationPolicy.DEFAULTS);

    @ParameterizedTest(name = "{0} bytes → {1}")
    @CsvSource({
        "0, HOT",
        "9999999, HOT",
        "10000000, HOT",
        "10000001, WARM",
        "100000000, WARM",
        "100000001, COLD",
        "150000000, COLD"
    })
    void cls01_tierBoundariesWithTheDefaultPolicy(long size, StorageTier tier) {
        ClassificationResult result = classifier.classify(new ClassificationRequest(DATASET, size));

        assertThat(result.tier()).isEqualTo(tier);
        assertThat(result.sizeBytes()).isEqualTo(size);
        assertThat(result.policy()).isEqualTo(ClassificationPolicy.DEFAULTS);
    }

    @ParameterizedTest(name = "{0} bytes")
    @CsvSource({"250000000", "250000001", "9223372036854775807"})
    void enforcesNoUploadCap(long size) {
        assertThat(classifier.classify(new ClassificationRequest(DATASET, size)).tier()).isEqualTo(StorageTier.COLD);
    }

    @Test
    void cls02_theResultAlwaysCarriesTheRequestsDatasetId() {
        Random random = new Random(31);
        for (int i = 0; i < 1_000; i++) {
            UUID id = new UUID(random.nextLong(), random.nextLong());
            long size = random.nextLong(0, 200_000_001);

            ClassificationResult result = classifier.classify(new ClassificationRequest(id, size));

            assertThat(result.datasetId()).isEqualTo(id);
            assertThat(result.tier()).isNotNull();
        }
    }

    @Test
    void cls02_aNullRequestIsRejected() {
        assertThatNullPointerException().isThrownBy(() -> classifier.classify(null));
    }

    @Test
    void usesOnlyThePolicyItWasGiven() {
        ClassificationPolicy policy = new ClassificationPolicy(5, 50);
        ThresholdDatasetClassifier custom = new ThresholdDatasetClassifier(policy);

        assertThat(custom.policy()).isSameAs(policy);
        assertThat(custom.classify(new ClassificationRequest(DATASET, 6)).tier()).isEqualTo(StorageTier.WARM);
        assertThat(custom.classify(new ClassificationRequest(DATASET, 51)).tier()).isEqualTo(StorageTier.COLD);
        assertThat(custom.classify(new ClassificationRequest(DATASET, 51)).policy()).isSameAs(policy);
    }

    @Test
    void isBuiltFromItsPolicyAlone() {
        assertThatNullPointerException().isThrownBy(() -> new ThresholdDatasetClassifier(null));
        Constructor<?>[] constructors = ThresholdDatasetClassifier.class.getConstructors();

        assertThat(constructors).singleElement()
                .satisfies(c -> assertThat(c.getParameterTypes()).containsExactly(ClassificationPolicy.class));
    }
}
