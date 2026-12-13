package io.github.rakshitsharma0402.dataorbit.storage.api;

import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * An artifact written by one attempt of a job, such as a pipeline output or a report (ADR-0018). The
 * attempt is part of the key, so a retry never overwrites an earlier attempt's output (ADR-0003,
 * generalized).
 *
 * @param workspaceId the workspace of the job
 * @param jobId the job
 * @param attemptId the attempt that writes the artifact
 * @param artifactName a short name chosen by code, never by a user: a lowercase letter or digit
 *     followed by up to 63 lowercase letters, digits, {@code _} or {@code -}
 */
public record JobArtifactObject(UUID workspaceId, UUID jobId, UUID attemptId, String artifactName)
        implements WorkspaceObject {

    private static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9_-]{0,63}");

    public JobArtifactObject {
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(jobId, "jobId");
        Objects.requireNonNull(attemptId, "attemptId");
        Objects.requireNonNull(artifactName, "artifactName");
        if (!NAME.matcher(artifactName).matches()) {
            throw new IllegalArgumentException(
                    "artifactName must be a lowercase letter or digit followed by up to 63 lowercase letters, digits, '_' or '-'");
        }
    }

    @Override
    public String objectKey() {
        return WORKSPACES + workspaceId + "/jobs/" + jobId + "/" + attemptId + "/" + artifactName;
    }
}
