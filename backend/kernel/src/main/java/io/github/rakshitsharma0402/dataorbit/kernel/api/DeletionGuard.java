package io.github.rakshitsharma0402.dataorbit.kernel.api;

import java.util.Optional;

/**
 * Port the catalog asks before deleting an asset version (specification 01, section 3). Domains
 * that depend on versions (lineage, pipelines) implement it, so the catalog never has to depend on
 * them.
 */
public interface DeletionGuard {

    /**
     * Whether the version must be kept.
     *
     * @return a short, safe reason (no data content or paths) if deletion must be refused, empty if
     *         this guard has no objection
     */
    Optional<String> refusal(WorkspaceContext context, AssetVersionId versionId);
}
