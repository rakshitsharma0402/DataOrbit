package io.github.rakshitsharma0402.dataorbit.web.application;

import io.github.rakshitsharma0402.dataorbit.execution.api.JobErrors;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobException;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskReview;
import io.github.rakshitsharma0402.dataorbit.execution.api.TaskState;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.web.application.ApiDtos.PageBody;
import io.github.rakshitsharma0402.dataorbit.web.application.JobDtos.MaintenanceTaskBody;
import io.github.rakshitsharma0402.dataorbit.web.application.JobDtos.ReviewRequest;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.ApiContract;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.CurrentSession;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/v2/workspaces/{workspaceId}/maintenance-tasks}: cleanup and expiry tasks, and confirmed
 * review actions for blocked ones (#110).
 */
@RestController
@RequestMapping("/api/v2/workspaces/{workspaceId}/maintenance-tasks")
public class MaintenanceTaskController {

    private static final Set<String> LIST_PARAMETERS = Set.of("state", "page", "size");

    private final TaskReview tasks;

    public MaintenanceTaskController(TaskReview tasks) {
        this.tasks = tasks;
    }

    /** The workspace's maintenance tasks, most recently changed first, optionally of one state. Permission job.read. */
    @ApiContract(permission = "job.read", errors = {"INVALID_REQUEST", "WORKSPACE_NOT_FOUND"})
    @GetMapping
    public PageBody<MaintenanceTaskBody> list(@PathVariable String workspaceId,
            @RequestParam(required = false) String state, @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size, HttpServletRequest request) {
        Params.rejectUnknown(request, LIST_PARAMETERS);
        TaskState filter = state == null ? null : Params.enumValue("state", state, TaskState.class);
        return PageBody.of(tasks.list(context(request, workspaceId), filter, Paging.of(page, size))
                .map(MaintenanceTaskBody::of));
    }

    /**
     * Confirmed review action on a blocked task: {@code RETRY} runs it again now, re-checking its
     * evidence, and is refused when the evidence is still uncertain; {@code CLOSE} ends it and keeps its
     * bytes. Permission job.review.
     */
    @ApiContract(permission = "job.review", errors = {"INVALID_REQUEST", "FORBIDDEN", "WORKSPACE_NOT_FOUND",
            "TASK_NOT_FOUND", "TASK_NOT_REVIEWABLE"})
    @PostMapping("/{taskId}/review")
    public MaintenanceTaskBody review(@PathVariable String workspaceId, @PathVariable String taskId,
            @RequestBody ReviewRequest review, HttpServletRequest request) {
        WorkspaceContext context = context(request, workspaceId);
        UUID id = taskInPath(taskId);
        return MaintenanceTaskBody.of(switch (JobController.reviewAction(review, "RETRY", "CLOSE")) {
            case "RETRY" -> tasks.reviewRetry(context, id);
            default -> tasks.reviewClose(context, id);
        });
    }

    private static UUID taskInPath(String text) {
        try {
            UUID id = UUID.fromString(text);
            if (id.toString().equals(text)) {
                return id;
            }
        } catch (IllegalArgumentException e) {
            // falls through
        }
        throw new JobException(JobErrors.TASK_NOT_FOUND, "The maintenance task does not exist.", null);
    }

    private static WorkspaceContext context(HttpServletRequest request, String workspaceId) {
        return CurrentSession.workspace(request, Ids.workspaceInPath(workspaceId));
    }
}
