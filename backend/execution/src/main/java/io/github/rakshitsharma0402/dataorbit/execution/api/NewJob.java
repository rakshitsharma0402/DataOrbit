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
 * @param scheduleId  the schedule that started the job, or {@code null}
 */
public record NewJob(WorkspaceId workspaceId, JobKind kind, UUID subjectId, Map<String, String> parameters,
        UUID scheduleId) {

    public NewJob(WorkspaceId workspaceId, JobKind kind, UUID subjectId, Map<String, String> parameters) {
        this(workspaceId, kind, subjectId, parameters, null);
    }

    public NewJob {
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(subjectId, "subjectId");
        parameters = parameters == null ? Map.of() : Map.copyOf(parameters);
    }
}
