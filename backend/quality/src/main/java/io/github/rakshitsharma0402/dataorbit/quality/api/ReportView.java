package io.github.rakshitsharma0402.dataorbit.quality.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * A recorded quality report (book 5.6: evaluated version, rules executed, timestamp, outcome, metrics
 * and failure details).
 *
 * @param reportId     the report
 * @param versionId    the evaluated version
 * @param ruleSetId    the rule set revision evaluated, or {@code null} when the asset had no rules
 * @param ruleSetRevision that revision's number, or {@code null}
 * @param jobId        the job that evaluated it, or {@code null}
 * @param outcome      the overall outcome
 * @param results      one result per rule, in rule order, with each rule's definition
 * @param evaluatedAt  when it was evaluated
 */
public record ReportView(UUID reportId, AssetVersionId versionId, UUID ruleSetId, Integer ruleSetRevision, JobId jobId,
        QualityOutcome outcome, List<Entry> results, Instant evaluatedAt) {

    /** One rule of the report: its definition and its result. */
    public record Entry(RuleView rule, RuleResult result) {
        public Entry {
            Objects.requireNonNull(rule, "rule");
            Objects.requireNonNull(result, "result");
        }
    }

    public ReportView {
        Objects.requireNonNull(reportId, "reportId");
        Objects.requireNonNull(versionId, "versionId");
        Objects.requireNonNull(outcome, "outcome");
        results = List.copyOf(results);
        Objects.requireNonNull(evaluatedAt, "evaluatedAt");
    }
}
