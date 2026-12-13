package io.github.rakshitsharma0402.dataorbit.quality.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import java.util.List;
import java.util.Optional;

/** Reads rule sets, reports and profiles. Permission {@code quality.read}. */
public interface QualityQueries {

    /** The asset's current rule set, if it has one. */
    Optional<RuleSetView> currentRuleSet(WorkspaceContext context, AssetId assetId);

    /** The version's reports, newest first. */
    List<ReportView> reportsForVersion(WorkspaceContext context, AssetVersionId versionId);

    /** The version's profile, if it was profiled. */
    Optional<ProfileView> profile(WorkspaceContext context, AssetVersionId versionId);
}
