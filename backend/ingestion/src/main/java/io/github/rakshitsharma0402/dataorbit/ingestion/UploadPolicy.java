package io.github.rakshitsharma0402.dataorbit.ingestion;

/**
 * Upload eligibility, fixed at startup (handbook chapters 07 and 14). The application builds it from
 * the validated settings; Ingestion never reads configuration.
 *
 * @param maxBytes the largest accepted upload in exact decimal bytes, positive. A declared size above
 *     it is refused at initialization; the actual streamed count is the final gate.
 */
public record UploadPolicy(long maxBytes) {

    public UploadPolicy {
        if (maxBytes <= 0) {
            throw new IllegalArgumentException("maxBytes must be positive");
        }
    }
}
