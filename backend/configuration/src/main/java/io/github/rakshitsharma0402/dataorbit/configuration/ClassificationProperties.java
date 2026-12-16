package io.github.rakshitsharma0402.dataorbit.configuration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The storage-tier thresholds, bound once from {@code dataorbit.classification.*} (handbook chapters
 * 09 and 14). Both are inclusive maxima in exact decimal bytes (1 MB = 1,000,000 bytes). A change
 * takes effect at the next start and is recorded as a new policy revision.
 *
 * @param hotMaxBytes the largest HOT size, at least 0 (default 10,000,000)
 * @param warmMaxBytes the largest WARM size, greater than {@code hotMaxBytes} (default 100,000,000)
 */
@ConfigurationProperties(prefix = "dataorbit.storage.classification")
public record ClassificationProperties(Long hotMaxBytes, Long warmMaxBytes) {

    static final String HOT_MAX_BYTES = "dataorbit.storage.classification.hot-max-bytes";
    static final String WARM_MAX_BYTES = "dataorbit.storage.classification.warm-max-bytes";

    public ClassificationProperties {
        NumericSetting.requireNotNegative(HOT_MAX_BYTES, hotMaxBytes);
        NumericSetting.requirePositive(WARM_MAX_BYTES, warmMaxBytes);
        if (warmMaxBytes <= hotMaxBytes) {
            throw new InvalidStartupSettingException(WARM_MAX_BYTES, "must be greater than " + HOT_MAX_BYTES);
        }
    }
}
