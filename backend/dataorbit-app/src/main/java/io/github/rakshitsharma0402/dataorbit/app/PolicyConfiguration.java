package io.github.rakshitsharma0402.dataorbit.app;

import io.github.rakshitsharma0402.dataorbit.execution.infrastructure.RuntimeOwnership;

import java.text.NumberFormat;
import java.time.Clock;
import java.util.Locale;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import io.github.rakshitsharma0402.dataorbit.classification.ClassificationPolicy;
import io.github.rakshitsharma0402.dataorbit.configuration.ClassificationPolicyRevisions;
import io.github.rakshitsharma0402.dataorbit.configuration.ClassificationProperties;
import io.github.rakshitsharma0402.dataorbit.configuration.CsvValidationProperties;
import io.github.rakshitsharma0402.dataorbit.configuration.InvalidStartupSettingException;
import io.github.rakshitsharma0402.dataorbit.configuration.PolicyRevision;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.CsvValidationPolicy;
import io.github.rakshitsharma0402.dataorbit.formats.infrastructure.validation.csv.StrictCsvFileValidator;

/**
 * Builds the immutable processing policies from the validated settings, once, at startup (handbook
 * chapter 14). Validation and Classification receive these objects; they never read configuration.
 *
 * <p>The classification thresholds are recorded as a policy revision after this process owns the
 * database, and the {@link ClassificationPolicy} is built from that recorded revision, so the policy
 * in use and its provenance can never differ (decision AY).
 */
@Configuration(proxyBeanMethods = false)
class PolicyConfiguration {

    private static final Logger LOG = LoggerFactory.getLogger(PolicyConfiguration.class);

    /** Timestamps are UTC instants (handbook chapter 13). */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    ClassificationPolicyRevisions classificationPolicyRevisions(
            JdbcClient jdbc, TransactionTemplate transaction, Clock clock) {
        return new JdbcClassificationPolicyRevisions(jdbc, transaction, clock);
    }

    /**
     * The effective revision. Requiring {@link RuntimeOwnership} means it is recorded only after
     * migrations and only by the process that owns the database.
     */
    @Bean
    PolicyRevision effectivePolicyRevision(
            ClassificationPolicyRevisions revisions, ClassificationProperties settings, RuntimeOwnership ownership) {
        PolicyRevision revision = revisions.recordIfChanged(settings.hotMaxBytes(), settings.warmMaxBytes());
        LOG.info("Classification policy revision {} (HOT up to {} bytes, WARM up to {} bytes)",
                revision.revision(), revision.hotMaxBytes(), revision.warmMaxBytes());
        return revision;
    }

    @Bean
    ClassificationPolicy classificationPolicy(PolicyRevision effectivePolicyRevision) {
        return new ClassificationPolicy(effectivePolicyRevision.hotMaxBytes(), effectivePolicyRevision.warmMaxBytes());
    }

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
