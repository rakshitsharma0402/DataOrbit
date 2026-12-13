package io.github.rakshitsharma0402.dataorbit.web.application;

import io.github.rakshitsharma0402.dataorbit.quality.api.ColumnProfile;
import io.github.rakshitsharma0402.dataorbit.quality.api.ProfileView;
import io.github.rakshitsharma0402.dataorbit.quality.api.ReportView;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleDefinition;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleSetView;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleView;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** Request and response bodies of the quality endpoints. */
public final class QualityDtos {

    private QualityDtos() {
    }

    /**
     * One rule. {@code type} is NOT_NULL, UNIQUE, RANGE, PATTERN, ALLOWED_VALUES or ROW_COUNT;
     * {@code severity} ERROR (the default) or WARNING.
     */
    public record QualityRule(String ruleId, String type, String column, BigDecimal min, BigDecimal max,
            String pattern, List<String> values, String severity) {

        static QualityRule of(RuleView rule) {
            RuleDefinition d = rule.definition();
            return new QualityRule(rule.ruleId().toString(), d.type().name(), d.column(), d.min(), d.max(),
                    d.pattern(), d.values(), d.severity().name());
        }
    }

    /** Body of {@code PUT .../quality-rules}: the asset's complete new rule list (empty removes all). */
    public record QualityRulesRequest(List<QualityRule> rules) {
    }

    /** The asset's current rules; revision 0 and no rules when none were ever defined. */
    public record QualityRules(String ruleSetId, int revision, List<QualityRule> rules, String createdAt) {

        static QualityRules of(RuleSetView set) {
            return new QualityRules(set.ruleSetId().toString(), set.revision(),
                    set.rules().stream().map(QualityRule::of).toList(), set.createdAt().toString());
        }

        static QualityRules none() {
            return new QualityRules(null, 0, List.of(), null);
        }
    }

    /** One rule's result in a report: counts, metrics and up to 20 failing line numbers. */
    public record QualityRuleResult(QualityRule rule, String status, long failingCount, Map<String, Object> metrics,
            List<Long> failingLines) {

        static QualityRuleResult of(ReportView.Entry entry) {
            return new QualityRuleResult(QualityRule.of(entry.rule()), entry.result().status().name(),
                    entry.result().failingCount(), entry.result().metrics(), entry.result().failingLines());
        }
    }

    /** A quality report: PASSED, FAILED (an ERROR rule failed) or ERROR (a rule could not be evaluated). */
    public record QualityReport(String reportId, String versionId, String ruleSetId, Integer ruleSetRevision,
            String jobId, String outcome, List<QualityRuleResult> results, String evaluatedAt) {

        static QualityReport of(ReportView report) {
            return new QualityReport(report.reportId().toString(), report.versionId().toString(),
                    report.ruleSetId() == null ? null : report.ruleSetId().toString(), report.ruleSetRevision(),
                    report.jobId() == null ? null : report.jobId().toString(), report.outcome().name(),
                    report.results().stream().map(QualityRuleResult::of).toList(), report.evaluatedAt().toString());
        }
    }

    /** One column of a profile. */
    public record ProfileColumn(String name, long emptyCount, boolean numeric, String minimum, String maximum) {

        static ProfileColumn of(ColumnProfile column) {
            return new ProfileColumn(column.name(), column.emptyCount(), column.numeric(), column.minimum(),
                    column.maximum());
        }
    }

    /** The basic profile of a version. */
    public record VersionProfile(String versionId, long rowCount, List<ProfileColumn> columns, String profiledAt) {

        static VersionProfile of(ProfileView profile) {
            return new VersionProfile(profile.versionId().toString(), profile.rowCount(),
                    profile.columns().stream().map(ProfileColumn::of).toList(), profile.profiledAt().toString());
        }
    }
}
