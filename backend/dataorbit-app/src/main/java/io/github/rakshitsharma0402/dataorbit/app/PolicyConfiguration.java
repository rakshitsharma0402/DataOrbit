package io.github.rakshitsharma0402.dataorbit.app;

import java.text.NumberFormat;
import java.util.Locale;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.github.rakshitsharma0402.dataorbit.configuration.CsvValidationProperties;
import io.github.rakshitsharma0402.dataorbit.configuration.InvalidStartupSettingException;
import io.github.rakshitsharma0402.dataorbit.validation.CsvValidationPolicy;
import io.github.rakshitsharma0402.dataorbit.validation.csv.StrictCsvFileValidator;

/**
 * Builds the immutable processing policies from the validated settings, once, at startup (handbook
 * chapter 14). Validation and Classification receive these objects; they never read configuration.
 */
@Configuration(proxyBeanMethods = false)
class PolicyConfiguration {

    /**
     * The CSV limits as an immutable policy. The field limit is also checked against what the parser
     * can enforce (ADR-0004), which {@code configuration} cannot know about.
     */
    @Bean
    CsvValidationPolicy csvValidationPolicy(CsvValidationProperties settings) {
        long ceiling = StrictCsvFileValidator.MAX_SUPPORTED_FIELD_UTF16_CODE_UNITS;
        if (settings.maxFieldUtf16CodeUnits() > ceiling) {
            throw new InvalidStartupSettingException(CsvValidationProperties.MAX_FIELD_UTF16_CODE_UNITS,
                    "must be at most " + NumberFormat.getIntegerInstance(Locale.ROOT).format(ceiling));
        }
        return new CsvValidationPolicy(
                settings.maxFieldUtf16CodeUnits(),
                settings.maxRecordBytes(),
                settings.maxColumns(),
                settings.maxReportedIssues());
    }
}
