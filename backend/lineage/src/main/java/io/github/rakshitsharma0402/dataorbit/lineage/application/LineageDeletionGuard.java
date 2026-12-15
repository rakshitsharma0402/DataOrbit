package io.github.rakshitsharma0402.dataorbit.lineage.application;

import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DeletionGuard;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.lineage.api.VersionAvailability;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Refuses deletion of a version while a version created from it is still available (specification
 * 02, section 2.10; book 5.12). Deleted and purged downstream versions do not hold it.
 */
public final class LineageDeletionGuard implements DeletionGuard {

    private final LineageRepository repository;
    private final VersionAvailability availability;

    public LineageDeletionGuard(LineageRepository repository, VersionAvailability availability) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.availability = Objects.requireNonNull(availability, "availability");
    }

    @Override
    public Optional<String> refusal(WorkspaceContext context, AssetVersionId versionId) {
        List<AssetVersionId> targets = repository.directTargets(context.workspaceId(), versionId);
        if (targets.isEmpty()) {
            return Optional.empty();
        }
        int live = availability.available(context, targets).size();
        return live == 0 ? Optional.empty()
                : Optional.of(live == 1 ? "1 available version was created from it"
                        : live + " available versions were created from it");
    }
}
