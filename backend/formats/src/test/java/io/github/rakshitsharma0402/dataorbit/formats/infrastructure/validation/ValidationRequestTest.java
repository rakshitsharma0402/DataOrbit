package io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import io.github.rakshitsharma0402.dataorbit.storage.api.StorageReference;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ValidationRequestTest {

    private static final UUID DATASET = UUID.fromString("0b7e3c1e-6a8f-4c2e-9d55-0f2a4a3f9b10");
    private static final StorageReference STAGED =
            new StorageReference("local", "staging/" + DATASET + "/5f1d2c3b-7e8a-4b9c-8d0e-1f2a3b4c5d6e.csv");

    @Test
    void carriesTheDatasetAndItsStagedReference() {
        ValidationRequest request = new ValidationRequest(DATASET, STAGED);

        assertThat(request.datasetId()).isEqualTo(DATASET);
        assertThat(request.stagedReference()).isEqualTo(STAGED);
    }

    @Test
    void rejectsNulls() {
        assertThatNullPointerException().isThrownBy(() -> new ValidationRequest(null, STAGED));
        assertThatNullPointerException().isThrownBy(() -> new ValidationRequest(DATASET, null));
    }
}
