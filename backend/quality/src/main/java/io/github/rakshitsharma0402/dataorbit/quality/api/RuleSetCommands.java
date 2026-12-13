package io.github.rakshitsharma0402.dataorbit.quality.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import java.util.List;

/** Defines rule sets (specification 02, section 2.4). */
public interface RuleSetCommands {

    /**
     * Records the asset's next rule set revision in one short transaction with
     * {@code quality.rule-set.defined}. An empty list removes every rule from later evaluations.
     * Permission {@code asset.write}. The caller checks that the asset exists and is live.
     *
     * @throws io.github.rakshitsharma0402.dataorbit.kernel.api.InvalidRequestException with one field
     *         error per invalid rule (at most 50 rules, at most 3 {@code UNIQUE} rules)
     */
    RuleSetView define(WorkspaceContext context, AssetId assetId, List<RuleDefinition> rules);
}
