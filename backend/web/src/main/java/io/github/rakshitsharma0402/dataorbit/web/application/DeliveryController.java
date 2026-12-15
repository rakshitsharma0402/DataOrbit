package io.github.rakshitsharma0402.dataorbit.web.application;

import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogQueries;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionSummary;
import io.github.rakshitsharma0402.dataorbit.delivery.api.DeliveryErrors;
import io.github.rakshitsharma0402.dataorbit.delivery.api.DeliveryException;
import io.github.rakshitsharma0402.dataorbit.delivery.api.DeliveryQueries;
import io.github.rakshitsharma0402.dataorbit.delivery.api.Download;
import io.github.rakshitsharma0402.dataorbit.delivery.api.DownloadService;
import io.github.rakshitsharma0402.dataorbit.delivery.api.ExportCommands;
import io.github.rakshitsharma0402.dataorbit.delivery.api.ExportDestination;
import io.github.rakshitsharma0402.dataorbit.delivery.api.ExportState;
import io.github.rakshitsharma0402.dataorbit.delivery.api.ExportView;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobQueries;
import io.github.rakshitsharma0402.dataorbit.execution.api.JobState;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.InvalidRequestException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Page;
import io.github.rakshitsharma0402.dataorbit.kernel.api.TypedId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.web.application.ApiDtos.PageBody;
import io.github.rakshitsharma0402.dataorbit.web.application.DeliveryDtos.Export;
import io.github.rakshitsharma0402.dataorbit.web.application.DeliveryDtos.ExportRequest;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.ApiContract;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.CurrentSession;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/**
 * File export and delivery history (book 5.15, #120). Downloads are verified against their recorded
 * size and SHA-256 before anything is sent.
 */
@RestController
@RequestMapping("/api/v2/workspaces/{workspaceId}")
public class DeliveryController {

    private static final Set<String> LIST_PARAMETERS = Set.of("versionId", "page", "size");

    private final ExportCommands commands;
    private final DeliveryQueries queries;
    private final DownloadService downloads;
    private final CatalogQueries catalog;
    private final JobQueries jobs;

    public DeliveryController(ExportCommands commands, DeliveryQueries queries, DownloadService downloads,
            CatalogQueries catalog, JobQueries jobs) {
        this.commands = commands;
        this.queries = queries;
        this.downloads = downloads;
        this.catalog = catalog;
        this.jobs = jobs;
    }

    /**
     * Requests an export of an available version; its {@code EXPORT} job copies and verifies the
     * bytes. Permission export.create.
     */
    @ApiContract(permission = "export.create", success = 202, errors = {"INVALID_REQUEST", "FORBIDDEN",
            "WORKSPACE_NOT_FOUND", "ASSET_NOT_FOUND", "ASSET_VERSION_NOT_FOUND", "VERSION_NOT_DOWNLOADABLE"})
    @PostMapping("/assets/{assetId}/versions/{versionNumber}/exports")
    public ResponseEntity<Export> request(@PathVariable String workspaceId, @PathVariable String assetId,
            @PathVariable String versionNumber, @RequestBody(required = false) ExportRequest body,
            HttpServletRequest request) {
        WorkspaceContext context = context(request, workspaceId);
        AssetId id = CatalogController.assetInPath(assetId);
        ExportDestination destination = body == null || body.destination() == null ? ExportDestination.FILE
                : body.destination();
        ExportView export = commands.request(context, id, CatalogController.versionInPath(id, versionNumber),
                destination);
        return ResponseEntity.accepted()
                .location(URI.create("/api/v2/workspaces/" + workspaceId + "/exports/" + export.exportId()))
                .body(describe(context, List.of(export)).getFirst());
    }

    /** The workspace's exports, newest first, optionally of one version. Permission asset.read. */
    @ApiContract(permission = "asset.read", errors = {"INVALID_REQUEST", "WORKSPACE_NOT_FOUND"})
    @GetMapping("/exports")
    public PageBody<Export> list(@PathVariable String workspaceId, @RequestParam(required = false) String versionId,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size,
            HttpServletRequest request) {
        Params.rejectUnknown(request, LIST_PARAMETERS);
        WorkspaceContext context = context(request, workspaceId);
        AssetVersionId version = null;
        if (versionId != null) {
            try {
                version = new AssetVersionId(TypedId.parseUuid(versionId));
            } catch (IllegalArgumentException e) {
                throw InvalidRequestException.field("versionId", "INVALID", "versionId must be a UUID.");
            }
        }
        Page<ExportView> found = queries.list(context, version, Paging.of(page, size));
        return new PageBody<>(describe(context, found.items()), found.page());
    }

    /** One export. Permission asset.read. */
    @ApiContract(permission = "asset.read", errors = {"INVALID_REQUEST", "WORKSPACE_NOT_FOUND", "EXPORT_NOT_FOUND"})
    @GetMapping("/exports/{exportId}")
    public Export find(@PathVariable String workspaceId, @PathVariable String exportId, HttpServletRequest request) {
        WorkspaceContext context = context(request, workspaceId);
        return describe(context, List.of(queries.find(context, exportInPath(exportId)))).getFirst();
    }

    /**
     * Streams a completed export's file with its SHA-256 in {@code X-Content-SHA256}, after verifying
     * it; an export of a deleted version cannot be downloaded. Permission asset.read.
     */
    @ApiContract(permission = "asset.read", errors = {"INVALID_REQUEST", "WORKSPACE_NOT_FOUND", "EXPORT_NOT_FOUND",
            "EXPORT_NOT_DOWNLOADABLE", "STORED_OBJECT_CHANGED", "SERVICE_UNAVAILABLE"})
    @GetMapping(path = "/exports/{exportId}/content", produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public ResponseEntity<StreamingResponseBody> content(@PathVariable String workspaceId,
            @PathVariable String exportId, HttpServletRequest request) {
        return stream(downloads.openExport(context(request, workspaceId), exportInPath(exportId)));
    }

    /** A verified download as an attachment with a safe file name and its SHA-256. */
    static ResponseEntity<StreamingResponseBody> stream(Download download) {
        StreamingResponseBody body = out -> copy(download, out);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(download.sizeBytes())
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(download.filename()).build().toString())
                .header("X-Content-SHA256", download.sha256())
                .header("X-Content-Type-Options", "nosniff")
                .body(body);
    }

    private static void copy(Download download, OutputStream out) throws IOException {
        try (Download open = download; InputStream in = open.stream()) {
            in.transferTo(out);
        }
    }

    /** Adds asset and version from one catalog query, and the job's state of exports still waiting for it. */
    private List<Export> describe(WorkspaceContext context, List<ExportView> exports) {
        Map<AssetVersionId, VersionSummary> versions = catalog.summarize(context,
                        exports.stream().map(ExportView::versionId).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(VersionSummary::versionId, Function.identity()));
        return exports.stream()
                .map(export -> Export.of(export, versions.get(export.versionId()),
                        export.state() == ExportState.REQUESTED ? jobs.find(context, export.jobId()).state()
                                : stateAfter(export)))
                .toList();
    }

    private static JobState stateAfter(ExportView export) {
        return export.state() == ExportState.COMPLETED ? JobState.SUCCEEDED : JobState.FAILED;
    }

    private static UUID exportInPath(String text) {
        try {
            return TypedId.parseUuid(text);
        } catch (IllegalArgumentException e) {
            throw new DeliveryException(DeliveryErrors.EXPORT_NOT_FOUND, "The export does not exist.", null);
        }
    }

    private static WorkspaceContext context(HttpServletRequest request, String workspaceId) {
        return CurrentSession.workspace(request, Ids.workspaceInPath(workspaceId));
    }
}
