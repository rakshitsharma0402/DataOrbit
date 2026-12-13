package io.github.rakshitsharma0402.dataorbit.execution.api;

import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * A job to create.
 *
 * @param workspaceId the workspace of the subject
 * @param kind        what the job does; its handler is chosen by kind
 * @param subjectId   the subject (ingestion request, pipeline version, export); one active job per subject
 * @param parameters  small, safe values the handler needs, possibly empty; never data content or paths
 */
public record NewJob(WorkspaceId workspaceId, JobKind kind, UUID subjectId, Map<String, String> parameters) {

    public NewJob {
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(subjectId, "subjectId");
        parameters = parameters == null ? Map.of() : Map.copyOf(parameters);
    }
}
