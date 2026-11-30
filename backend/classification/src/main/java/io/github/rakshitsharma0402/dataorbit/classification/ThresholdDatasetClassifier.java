package io.github.rakshitsharma0402.dataorbit.classification;

import java.util.Objects;

/**
 * Classifies by the inclusive decimal-byte thresholds of one immutable policy (handbook chapter 09).
 * It enforces no upload cap: any non-negative size gets a tier.
 */
public final class ThresholdDatasetClassifier implements DatasetClassifier {

    private final ClassificationPolicy policy;

    public ThresholdDatasetClassifier(ClassificationPolicy policy) {
        this.policy = Objects.requireNonNull(policy, "policy");
    }

    /** The policy every result of this classifier is decided with. */
    public ClassificationPolicy policy() {
        return policy;
    }

    @Override
    public ClassificationResult classify(ClassificationRequest request) {
        Objects.requireNonNull(request, "request");
        return new ClassificationResult(
                request.datasetId(), request.sizeBytes(), policy.tierFor(request.sizeBytes()), policy);
    }
}
