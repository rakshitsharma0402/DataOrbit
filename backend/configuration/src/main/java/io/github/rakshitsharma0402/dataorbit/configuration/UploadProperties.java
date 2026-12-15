package io.github.rakshitsharma0402.dataorbit.configuration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Upload eligibility, bound once from {@code dataorbit.upload.*} (handbook chapters 07 and 14).
 *
 * @param maxBytes the largest accepted upload in exact decimal bytes (default 250,000,000). A
 *     declared size above it is refused early; the actual streamed byte count is the final gate.
 */
@ConfigurationProperties(prefix = "dataorbit.ingestion.upload")
public record UploadProperties(Long maxBytes) {

    static final String MAX_BYTES = "dataorbit.ingestion.upload.max-bytes";

    public UploadProperties {
        NumericSetting.requirePositive(MAX_BYTES, maxBytes);
    }
}
