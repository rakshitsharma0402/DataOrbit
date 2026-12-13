package io.github.rakshitsharma0402.dataorbit.quality.application;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import io.github.rakshitsharma0402.dataorbit.quality.api.ProfileView;
import io.github.rakshitsharma0402.dataorbit.quality.api.QualityEvaluation;
import io.github.rakshitsharma0402.dataorbit.quality.api.ReportView;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleSetView;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence of rule sets, reports and profiles. Only {@code quality_} tables. */
public interface QualityRepository {

    /**
     * Serializes rule set revisions of one asset for the rest of the transaction and returns the next
     * revision number.
     */
    int lockNextRevision(WorkspaceId workspaceId, AssetId assetId);

    /** Inserts a rule set revision with its rules, as given in {@code ruleSet}. */
    void insertRuleSet(WorkspaceId workspaceId, RuleSetView ruleSet, AccountId createdBy);

    Optional<RuleSetView> currentRuleSet(WorkspaceId workspaceId, AssetId assetId);

    /** Inserts a report with one result per rule. */
    void insertReport(WorkspaceId workspaceId, UUID reportId, AssetVersionId versionId, JobId jobId,
            QualityEvaluation evaluation, Instant evaluatedAt);

    /** Inserts the version's profile unless it already has one; true when inserted. */
    boolean insertProfile(WorkspaceId workspaceId, AssetVersionId versionId, QualityEvaluation evaluation,
            Instant profiledAt);

    List<ReportView> reportsForVersion(WorkspaceId workspaceId, AssetVersionId versionId);

    Optional<ProfileView> profile(WorkspaceId workspaceId, AssetVersionId versionId);
}
