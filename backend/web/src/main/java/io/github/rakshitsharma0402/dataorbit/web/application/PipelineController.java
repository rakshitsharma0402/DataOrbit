package io.github.rakshitsharma0402.dataorbit.web.application;

import io.github.rakshitsharma0402.dataorbit.kernel.api.InvalidRequestException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PipelineId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.NewDefinition;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.PipelineCommands;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.PipelineQueries;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.PipelineVersionView;
import io.github.rakshitsharma0402.dataorbit.pipelines.api.SourceFormat;
import io.github.rakshitsharma0402.dataorbit.web.application.ApiDtos.PageBody;
import io.github.rakshitsharma0402.dataorbit.web.application.PipelineDtos.DefinitionCheck;
import io.github.rakshitsharma0402.dataorbit.web.application.PipelineDtos.DefinitionRequest;
import io.github.rakshitsharma0402.dataorbit.web.application.PipelineDtos.Pipeline;
import io.github.rakshitsharma0402.dataorbit.web.application.PipelineDtos.PipelineVersion;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.ApiContract;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.CurrentSession;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Set;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Pipelines written as code (book 3.6, specification 06): create, publish versions, check a definition,
 * and read pipelines, versions and their read-only graphs. An invalid definition is answered with
 * {@code 422 PIPELINE_DEFINITION_INVALID}, whose {@code fieldErrors} carry a JSON Pointer per problem.
 */
@RestController
@RequestMapping(path = "/api/v2/workspaces/{workspaceId}/pipelines", produces = MediaType.APPLICATION_JSON_VALUE)
public class PipelineController {

    private static final Set<String> PAGE_PARAMETERS = Set.of("page", "size");

    private final PipelineCommands commands;
    private final PipelineQueries queries;

    public PipelineController(PipelineCommands commands, PipelineQueries queries) {
        this.commands = commands;
        this.queries = queries;
    }

    /** The workspace's pipelines by name. Permission pipeline.read. */
    @ApiContract(permission = "pipeline.read", errors = {"INVALID_REQUEST", "WORKSPACE_NOT_FOUND"})
    @GetMapping
    public PageBody<Pipeline> list(@PathVariable String workspaceId, @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size, HttpServletRequest request) {
        Params.rejectUnknown(request, PAGE_PARAMETERS);
        return PageBody.of(queries.list(context(request, workspaceId), Paging.of(page, size)).map(Pipeline::of));
    }

    /** Creates a pipeline from a valid definition, as its active version 1. Permission pipeline.write. */
    @ApiContract(permission = "pipeline.write", success = 201, errors = {"INVALID_REQUEST", "FORBIDDEN",
            "WORKSPACE_NOT_FOUND", "PIPELINE_NAME_TAKEN", "PIPELINE_DEFINITION_INVALID"})
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<PipelineVersion> create(@PathVariable String workspaceId,
            @RequestBody DefinitionRequest body, HttpServletRequest request) {
        PipelineVersionView created = commands.create(context(request, workspaceId), definition(body));
        return ResponseEntity.created(URI.create(versionPath(workspaceId, created))).body(PipelineVersion.of(created));
    }

    /** Checks a definition without storing it. Permission pipeline.read. */
    @ApiContract(permission = "pipeline.read", errors = {"INVALID_REQUEST", "WORKSPACE_NOT_FOUND"})
    @PostMapping(path = "/validate", consumes = MediaType.APPLICATION_JSON_VALUE)
    public DefinitionCheck validate(@PathVariable String workspaceId, @RequestBody DefinitionRequest body,
            HttpServletRequest request) {
        NewDefinition definition = definition(body);
        return DefinitionCheck.of(commands.validate(context(request, workspaceId), definition.format(),
                definition.text()));
    }

    /** One pipeline. Permission pipeline.read. */
    @ApiContract(permission = "pipeline.read", errors = {"INVALID_REQUEST", "WORKSPACE_NOT_FOUND", "PIPELINE_NOT_FOUND"})
    @GetMapping("/{pipelineId}")
    public Pipeline find(@PathVariable String workspaceId, @PathVariable String pipelineId, HttpServletRequest request) {
        return Pipeline.of(queries.find(context(request, workspaceId), pipelineInPath(pipelineId)));
    }

    /** The pipeline's versions, newest first. Permission pipeline.read. */
    @ApiContract(permission = "pipeline.read", errors = {"INVALID_REQUEST", "WORKSPACE_NOT_FOUND", "PIPELINE_NOT_FOUND"})
    @GetMapping("/{pipelineId}/versions")
    public PageBody<PipelineVersion> versions(@PathVariable String workspaceId, @PathVariable String pipelineId,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size,
            HttpServletRequest request) {
        Params.rejectUnknown(request, PAGE_PARAMETERS);
        return PageBody.of(queries.versions(context(request, workspaceId), pipelineInPath(pipelineId),
                Paging.of(page, size)).map(PipelineVersion::of));
    }

    /**
     * Publishes the next version; a valid one becomes active unless it is a draft. The definition's name
     * must stay the pipeline's name. Permission pipeline.write.
     */
    @ApiContract(permission = "pipeline.write", success = 201, errors = {"INVALID_REQUEST", "FORBIDDEN",
            "WORKSPACE_NOT_FOUND", "PIPELINE_NOT_FOUND", "PIPELINE_DEFINITION_INVALID"})
    @PostMapping(path = "/{pipelineId}/versions", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<PipelineVersion> publish(@PathVariable String workspaceId, @PathVariable String pipelineId,
            @RequestBody DefinitionRequest body, HttpServletRequest request) {
        PipelineVersionView published = commands.publishVersion(context(request, workspaceId),
                pipelineInPath(pipelineId), definition(body));
        return ResponseEntity.created(URI.create(versionPath(workspaceId, published)))
                .body(PipelineVersion.of(published));
    }

    /** One version with its text, canonical form, validation result and graph. Permission pipeline.read. */
    @ApiContract(permission = "pipeline.read", errors = {"INVALID_REQUEST", "WORKSPACE_NOT_FOUND", "PIPELINE_NOT_FOUND",
            "PIPELINE_VERSION_NOT_FOUND"})
    @GetMapping("/{pipelineId}/versions/{versionNumber}")
    public PipelineVersion version(@PathVariable String workspaceId, @PathVariable String pipelineId,
            @PathVariable String versionNumber, HttpServletRequest request) {
        return PipelineVersion.of(queries.findVersion(context(request, workspaceId), pipelineInPath(pipelineId),
                versionInPath(versionNumber)));
    }

    /** Makes a stored valid version the active one. Permission pipeline.write. */
    @ApiContract(permission = "pipeline.write", errors = {"INVALID_REQUEST", "FORBIDDEN", "WORKSPACE_NOT_FOUND",
            "PIPELINE_NOT_FOUND", "PIPELINE_VERSION_NOT_FOUND", "PIPELINE_VERSION_INVALID"})
    @PostMapping("/{pipelineId}/versions/{versionNumber}/activate")
    public PipelineVersion activate(@PathVariable String workspaceId, @PathVariable String pipelineId,
            @PathVariable String versionNumber, HttpServletRequest request) {
        return PipelineVersion.of(commands.activate(context(request, workspaceId), pipelineInPath(pipelineId),
                versionInPath(versionNumber)));
    }

    private static NewDefinition definition(DefinitionRequest body) {
        if (body == null || body.definition() == null) {
            throw InvalidRequestException.field("definition", "REQUIRED", "definition is required.");
        }
        SourceFormat format = body.format() == null ? SourceFormat.YAML
                : Params.enumValue("format", body.format(), SourceFormat.class);
        return new NewDefinition(format, body.definition(), Boolean.TRUE.equals(body.draft()));
    }

    static PipelineId pipelineInPath(String pipelineId) {
        try {
            return PipelineId.parse(pipelineId);
        } catch (IllegalArgumentException e) {
            throw InvalidRequestException.field("pipelineId", "INVALID", "pipelineId must be a UUID.");
        }
    }

    private static int versionInPath(String versionNumber) {
        try {
            int number = Integer.parseInt(versionNumber);
            if (number >= 1) {
                return number;
            }
        } catch (NumberFormatException e) {
            // reported below
        }
        throw InvalidRequestException.field("versionNumber", "INVALID", "versionNumber must be a whole number of 1 or more.");
    }

    private static String versionPath(String workspaceId, PipelineVersionView version) {
        return "/api/v2/workspaces/" + workspaceId + "/pipelines/" + version.pipelineId() + "/versions/"
                + version.versionNumber();
    }

    private static WorkspaceContext context(HttpServletRequest request, String workspaceId) {
        return CurrentSession.workspace(request, Ids.workspaceInPath(workspaceId));
    }
}
