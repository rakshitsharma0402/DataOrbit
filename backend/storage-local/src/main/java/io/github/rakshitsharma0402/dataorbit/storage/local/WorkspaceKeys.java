package io.github.rakshitsharma0402.dataorbit.storage.local;

import io.github.rakshitsharma0402.dataorbit.storage.api.AssetVersionObject;
import io.github.rakshitsharma0402.dataorbit.storage.api.JobArtifactObject;
import io.github.rakshitsharma0402.dataorbit.storage.api.WorkspaceObject;
import java.util.List;

/**
 * The object key layouts this adapter knows (ADR-0018, specification 07 section 3.1).
 *
 * <p>New objects live under {@code workspaces/<workspaceId>/}; V1 objects keep their keys under
 * {@code staging/}, {@code hot/}, {@code warm/}, {@code cold/} and {@code quarantine/}. Keys are
 * built from identifiers only.
 */
final class WorkspaceKeys {

    /** Prefix of every v2 workspace object. */
    static final String WORKSPACES = "workspaces/";

    /** The V1 areas whose finalized objects may be removed with verified evidence. */
    private static final List<String> V1_RETAINED_AREAS = List.of("hot/", "warm/", "cold/", "quarantine/");

    private WorkspaceKeys() {}

    /** The key of a new workspace object. */
    static String keyOf(WorkspaceObject target) {
        return switch (target) {
            case AssetVersionObject version -> WORKSPACES + version.workspaceId() + "/assets/" + version.assetId()
                    + "/versions/" + version.versionId() + "/content";
            case JobArtifactObject artifact -> WORKSPACES + artifact.workspaceId() + "/jobs/" + artifact.jobId() + "/"
                    + artifact.attemptId() + "/" + artifact.artifactName();
        };
    }

    /** Whether a key is a workspace object or a V1 retained object, the objects {@code remove} accepts. */
    static boolean isRemovable(String key) {
        if (key.endsWith(LocalFiles.PART_SUFFIX)) {
            return false;
        }
        if (key.startsWith(WORKSPACES)) {
            return true;
        }
        for (String area : V1_RETAINED_AREAS) {
            if (key.startsWith(area)) {
                return true;
            }
        }
        return false;
    }
}
