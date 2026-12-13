package io.github.rakshitsharma0402.dataorbit.web.application;

import io.github.rakshitsharma0402.dataorbit.execution.api.JobException;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobQueries;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.IngestionCommands;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.IngestionErrors;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.IngestionException;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.IngestionQueries;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.IngestionView;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.NewIngestion;
import io.github.rakshitsharma0402.dataorbit.ingestion.api.UploadState;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessDeniedException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.InvalidRequestException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.web.application.ApiDtos.PageBody;
import io.github.rakshitsharma0402.dataorbit.web.application.IngestionDtos.CreateIngestionRequest;
import io.github.rakshitsharma0402.dataorbit.web.application.IngestionDtos.IngestionRequest;
import io.github.rakshitsharma0402.dataorbit.web.application.JobDtos.Job;
import io.github.rakshitsharma0402.dataorbit.web.application.JobDtos.ReviewRequest;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.ApiContract;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.CurrentSession;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URI;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The three-phase ingestion of v2 (specification 05, section 2.2): create a request, stream its
 * content, submit it as a job. A lost response to create or submit is retried safely with the same
 * {@code Idempotency-Key}; a lost upload response is checked with a {@code GET} first.
 */
@RestController
@RequestMapping("/api/v2/workspaces/{workspaceId}/ingestion-requests")
public class IngestionController {

    private static final Set<String> LIST_PARAMETERS = Set.of("uploadState", "page", "size");

    private final IngestionCommands commands;
    private final IngestionQueries queries;
    private final JobQueries jobs;

    public IngestionController(IngestionCommands commands, IngestionQueries queries, JobQueries jobs) {
        this.commands = commands;
        this.queries = queries;
        this.jobs = jobs;
    }

    /**
     * The workspace's ingestion requests, newest first, optionally in one upload state, each with the
     * current state of its job. Permission workspace.read.
     */
    @ApiContract(permission = "workspace.read", errors = {"INVALID_REQUEST", "WORKSPACE_NOT_FOUND"})
    @GetMapping
    public PageBody<IngestionRequest> list(@PathVariable String workspaceId,
            @RequestParam(required = false) String uploadState, @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size, HttpServletRequest request) {
        Params.rejectUnknown(request, LIST_PARAMETERS);
        UploadState filter = uploadState == null ? null : Params.enumValue("uploadState", uploadState, UploadState.class);
        WorkspaceContext context = context(request, workspaceId);
        return PageBody.of(queries.list(context, filter, Paging.of(page, size)).map(view -> withJob(context, view)));
    }

    private IngestionRequest withJob(WorkspaceContext context, IngestionView view) {
        if (view.jobId() == null) {
            return IngestionRequest.of(view);
        }
        try {
            return IngestionRequest.of(view, jobs.find(context, view.jobId()).state());
        } catch (JobException | AccessDeniedException e) {
            return IngestionRequest.of(view);
        }
    }

    /**
     * Creates an ingestion request for a new asset ({@code targetAssetName}, defaulting to the file name)
     * or a new version of an existing one ({@code targetAssetId}). The format is declared or detected from
     * the file name. Permission ingestion.create.
     */
    @ApiContract(permission = "ingestion.create", success = 201, errors = {"INVALID_REQUEST", "FORBIDDEN",
            "WORKSPACE_NOT_FOUND", "ASSET_NOT_FOUND", "ASSET_NAME_TAKEN", "FORMAT_NOT_SUPPORTED", "UPLOAD_TOO_LARGE"})
    @PostMapping
    public ResponseEntity<IngestionRequest> create(@PathVariable String workspaceId,
            @RequestBody CreateIngestionRequest create, HttpServletRequest request) {
        if (create.connectorId() == null) {
            throw InvalidRequestException.field("connectorId", "REQUIRED", "connectorId is required.");
        }
        AssetId target = null;
        if (create.targetAssetId() != null) {
            try {
                target = AssetId.parse(create.targetAssetId());
            } catch (IllegalArgumentException e) {
                throw InvalidRequestException.field("targetAssetId", "INVALID", "targetAssetId must be a UUID.");
            }
        }
        IngestionView created = commands.initialize(context(request, workspaceId), new NewIngestion(
                create.connectorId(), target, create.targetAssetName(), create.originalFilename(),
                create.declaredSizeBytes(), create.formatId(), create.formatOptions()));
        return ResponseEntity.created(URI.create("/api/v2/workspaces/" + workspaceId + "/ingestion-requests/"
                + created.requestId())).body(IngestionRequest.of(created));
    }

    /** One ingestion request. Permission workspace.read. */
    @ApiContract(permission = "workspace.read", errors = {"INVALID_REQUEST", "WORKSPACE_NOT_FOUND",
            "INGESTION_REQUEST_NOT_FOUND"})
    @GetMapping("/{requestId}")
    public IngestionRequest find(@PathVariable String workspaceId, @PathVariable String requestId,
            HttpServletRequest request) {
        WorkspaceContext context = context(request, workspaceId);
        return withJob(context, queries.find(context, requestInPath(requestId)));
    }

    /**
     * Streams the request's content ({@code application/octet-stream}) to staging, counting bytes and
     * computing SHA-256. An optional {@code X-Content-SHA256} must match. Permission ingestion.create.
     */
    @ApiContract(permission = "ingestion.create", errors = {"INVALID_REQUEST", "FORBIDDEN", "WORKSPACE_NOT_FOUND",
            "INGESTION_REQUEST_NOT_FOUND", "UPLOAD_TOO_LARGE", "UPLOAD_CONFLICT", "UPLOAD_INCOMPLETE",
            "UPLOAD_RECOVERY_REQUIRED", "CONTENT_CHECKSUM_MISMATCH", "SERVICE_UNAVAILABLE"})
    @PutMapping(path = "/{requestId}/content", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public IngestionRequest upload(@PathVariable String workspaceId, @PathVariable String requestId,
            @RequestHeader(name = "X-Content-SHA256", required = false) String sha256, HttpServletRequest request)
            throws IOException {
        return IngestionRequest.of(commands.upload(context(request, workspaceId), requestInPath(requestId),
                request.getInputStream(), sha256));
    }

    /**
     * Submits staged content: creates the ingestion job and answers {@code 202} with it. Follow the job
     * at {@code /jobs/{jobId}} or over the WebSocket. Permission ingestion.create.
     */
    @ApiContract(permission = "ingestion.create", success = 202, errors = {"INVALID_REQUEST", "FORBIDDEN",
            "WORKSPACE_NOT_FOUND", "INGESTION_REQUEST_NOT_FOUND", "UPLOAD_INCOMPLETE", "UPLOAD_RECOVERY_REQUIRED",
            "INGESTION_ALREADY_FINISHED", "JOB_CONFLICT"})
    @PostMapping("/{requestId}/submit")
    public ResponseEntity<Job> submit(@PathVariable String workspaceId, @PathVariable String requestId,
            HttpServletRequest request) {
        Job job = Job.of(commands.submit(context(request, workspaceId), requestInPath(requestId)));
        return ResponseEntity.accepted()
                .location(URI.create("/api/v2/workspaces/" + workspaceId + "/jobs/" + job.jobId()))
                .body(job);
    }

    /**
     * Confirmed review action on an upload that needs review: {@code DISCARD_UPLOAD} re-checks the
     * attempt's staging object, removes it with exactly the measured size and SHA-256 when it is there
     * and readable, and returns the request to {@code INITIALIZED}; uncertain evidence refuses the
     * action. Permission job.review.
     */
    @ApiContract(permission = "job.review", errors = {"INVALID_REQUEST", "FORBIDDEN", "WORKSPACE_NOT_FOUND",
            "INGESTION_REQUEST_NOT_FOUND", "UPLOAD_CONFLICT", "UPLOAD_RECOVERY_REQUIRED"})
    @PostMapping("/{requestId}/review")
    public IngestionRequest review(@PathVariable String workspaceId, @PathVariable String requestId,
            @RequestBody ReviewRequest review, HttpServletRequest request) {
        JobController.reviewAction(review, "DISCARD_UPLOAD");
        return IngestionRequest.of(commands.reviewDiscardUpload(context(request, workspaceId), requestInPath(requestId)));
    }

    private static UUID requestInPath(String text) {
        try {
            UUID id = UUID.fromString(text);
            if (id.toString().equals(text.toLowerCase(java.util.Locale.ROOT))) {
                return id;
            }
        } catch (IllegalArgumentException e) {
            // reported below
        }
        throw new IngestionException(IngestionErrors.INGESTION_REQUEST_NOT_FOUND, "The ingestion request does not exist.",
                null);
    }

    private static WorkspaceContext context(HttpServletRequest request, String workspaceId) {
        return CurrentSession.workspace(request, Ids.workspaceInPath(workspaceId));
    }
}
