package io.github.rakshitsharma0402.dataorbit.web.application;

import io.github.rakshitsharma0402.dataorbit.execution.api.JobCommands;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobErrors;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobEventView;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobException;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobQueries;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobState;
import io.github.rakshitsharma0402.dataorbit.kernel.api.InvalidRequestException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.JobId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.web.application.ApiDtos.ListBody;
import io.github.rakshitsharma0402.dataorbit.web.application.ApiDtos.PageBody;
import io.github.rakshitsharma0402.dataorbit.web.application.JobDtos.Job;
import io.github.rakshitsharma0402.dataorbit.web.application.JobDtos.ReviewRequest;
import io.github.rakshitsharma0402.dataorbit.web.application.JobDtos.JobAttempt;
import io.github.rakshitsharma0402.dataorbit.web.application.JobDtos.JobEvent;
import io.github.rakshitsharma0402.dataorbit.web.application.JobDtos.JobEventPage;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.ApiContract;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.CurrentSession;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Set;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** {@code /api/v2/workspaces/{workspaceId}/jobs}: jobs of every kind, their attempts and history (#107). */
@RestController
@RequestMapping("/api/v2/workspaces/{workspaceId}/jobs")
public class JobController {

    private static final Set<String> LIST_PARAMETERS = Set.of("state", "page", "size");
    private static final Set<String> EVENT_PARAMETERS = Set.of("afterSequence", "limit");

    private final JobCommands commands;
    private final JobQueries queries;

    public JobController(JobCommands commands, JobQueries queries) {
        this.commands = commands;
        this.queries = queries;
    }

    /** The workspace's jobs, newest first, optionally of one state. Permission job.read. */
    @ApiContract(permission = "job.read", errors = {"INVALID_REQUEST", "WORKSPACE_NOT_FOUND"})
    @GetMapping
    public PageBody<Job> list(@PathVariable String workspaceId, @RequestParam(required = false) String state,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size,
            HttpServletRequest request) {
        Params.rejectUnknown(request, LIST_PARAMETERS);
        JobState filter = state == null ? null : Params.enumValue("state", state, JobState.class);
        return PageBody.of(queries.list(context(request, workspaceId), filter, Paging.of(page, size)).map(Job::of));
    }

    /** One job. Permission job.read. */
    @ApiContract(permission = "job.read", errors = {"INVALID_REQUEST", "WORKSPACE_NOT_FOUND", "JOB_NOT_FOUND"})
    @GetMapping("/{jobId}")
    public Job find(@PathVariable String workspaceId, @PathVariable String jobId, HttpServletRequest request) {
        return Job.of(queries.find(context(request, workspaceId), jobInPath(jobId)));
    }

    /** The job's attempts, oldest first. Permission job.read. */
    @ApiContract(permission = "job.read", errors = {"INVALID_REQUEST", "WORKSPACE_NOT_FOUND", "JOB_NOT_FOUND"})
    @GetMapping("/{jobId}/attempts")
    public ListBody<JobAttempt> attempts(@PathVariable String workspaceId, @PathVariable String jobId,
            HttpServletRequest request) {
        return new ListBody<>(queries.attempts(context(request, workspaceId), jobInPath(jobId)).stream()
                .map(JobAttempt::of).toList());
    }

    /**
     * The job's append-only history after {@code afterSequence} (default 0), at most {@code limit}
     * entries (1 to 500, default 100). Permission job.read.
     */
    @ApiContract(permission = "job.read", errors = {"INVALID_REQUEST", "WORKSPACE_NOT_FOUND", "JOB_NOT_FOUND"})
    @GetMapping("/{jobId}/events")
    public JobEventPage events(@PathVariable String workspaceId, @PathVariable String jobId,
            @RequestParam(required = false) Long afterSequence, @RequestParam(required = false) Integer limit,
            HttpServletRequest request) {
        Params.rejectUnknown(request, EVENT_PARAMETERS);
        long after = afterSequence == null ? 0 : afterSequence;
        int size = limit == null ? 100 : limit;
        if (after < 0) {
            throw InvalidRequestException.field("afterSequence", "OUT_OF_RANGE", "afterSequence must be 0 or more.");
        }
        if (size < 1 || size > 500) {
            throw InvalidRequestException.field("limit", "OUT_OF_RANGE", "limit must be between 1 and 500.");
        }
        List<JobEventView> events = queries.events(context(request, workspaceId), jobInPath(jobId), after, size);
        long next = events.isEmpty() ? after : events.getLast().sequence();
        return new JobEventPage(events.stream().map(JobEvent::of).toList(), next);
    }

    /**
     * Cancels a job: at once when it is queued or waiting for a retry; a running job stops at its
     * next safe point. Permission job.cancel.
     */
    @ApiContract(permission = "job.cancel", errors = {"INVALID_REQUEST", "FORBIDDEN", "WORKSPACE_NOT_FOUND",
            "JOB_NOT_FOUND", "JOB_ALREADY_FINISHED", "JOB_NOT_REVIEWABLE", "JOB_CONFLICT"})
    @PostMapping("/{jobId}/cancel")
    public Job cancel(@PathVariable String workspaceId, @PathVariable String jobId, HttpServletRequest request) {
        return Job.of(commands.cancel(context(request, workspaceId), jobInPath(jobId)));
    }

    /**
     * Confirmed review action on a job that needs review: {@code RETRY} re-examines the evidence and
     * queues one more attempt only when it is now clean; {@code CLOSE} ends it as failed and keeps its
     * bytes. Permission job.review.
     */
    @ApiContract(permission = "job.review", errors = {"INVALID_REQUEST", "FORBIDDEN", "WORKSPACE_NOT_FOUND",
            "JOB_NOT_FOUND", "JOB_NOT_REVIEWABLE"})
    @PostMapping("/{jobId}/review")
    public Job review(@PathVariable String workspaceId, @PathVariable String jobId, @RequestBody ReviewRequest review,
            HttpServletRequest request) {
        WorkspaceContext context = context(request, workspaceId);
        JobId id = jobInPath(jobId);
        return switch (reviewAction(review, "RETRY", "CLOSE")) {
            case "RETRY" -> Job.of(commands.reviewRetry(context, id));
            default -> Job.of(commands.reviewClose(context, id));
        };
    }

    /** The review action of a request body, one of {@code allowed}. */
    static String reviewAction(ReviewRequest review, String... allowed) {
        if (review == null || review.action() == null) {
            throw InvalidRequestException.field("action", "REQUIRED", "action is required.");
        }
        for (String action : allowed) {
            if (action.equals(review.action())) {
                return action;
            }
        }
        throw InvalidRequestException.field("action", "INVALID", "action must be one of " + String.join(", ", allowed) + ".");
    }

    static JobId jobInPath(String text) {
        try {
            return JobId.parse(text);
        } catch (IllegalArgumentException e) {
            throw new JobException(JobErrors.JOB_NOT_FOUND, "The job does not exist.", null);
        }
    }

    private static WorkspaceContext context(HttpServletRequest request, String workspaceId) {
        return CurrentSession.workspace(request, Ids.workspaceInPath(workspaceId));
    }
}
