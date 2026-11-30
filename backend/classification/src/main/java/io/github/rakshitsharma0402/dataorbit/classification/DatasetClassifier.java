package io.github.rakshitsharma0402.dataorbit.classification;

/**
 * Chooses the storage tier of a valid dataset from its exact size (handbook chapter 09).
 *
 * <p>An implementation receives its {@link ClassificationPolicy} once, at construction. It does no
 * I/O, writes no SQL and never reads configuration. Its result always carries the request's dataset
 * ID; a caller that gets anything else must treat it as an operational failure and preserve staging.
 */
public interface DatasetClassifier {

    ClassificationResult classify(ClassificationRequest request);
}
