package io.github.rakshitsharma0402.dataorbit.web.application;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetChange;
import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetCommands;
import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetFilter;
import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetSort;
import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetState;
import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetType;
import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetVersionCommands;
import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetView;
import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogErrors;
import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogException;
import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogQueries;
import io.github.rakshitsharma0402.dataorbit.catalog.api.NewAsset;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionContent;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionState;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.InvalidRequestException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.KernelErrors;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ResourceRef;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.web.application.ApiDtos.ListBody;
import io.github.rakshitsharma0402.dataorbit.web.application.ApiDtos.PageBody;
import io.github.rakshitsharma0402.dataorbit.web.application.CatalogDtos.Asset;
import io.github.rakshitsharma0402.dataorbit.web.application.CatalogDtos.AssetVersion;
import io.github.rakshitsharma0402.dataorbit.web.application.CatalogDtos.CreateAssetRequest;
import io.github.rakshitsharma0402.dataorbit.web.application.CatalogDtos.Deletion;
import io.github.rakshitsharma0402.dataorbit.web.application.CatalogDtos.SchemaChangeBody;
import io.github.rakshitsharma0402.dataorbit.web.application.CatalogDtos.UpdateAssetRequest;
import io.github.rakshitsharma0402.dataorbit.web.application.CatalogDtos.VersionSchema;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionUpload;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionView;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionUploads;
import io.github.rakshitsharma0402.dataorbit.formats.api.RegisteredSchema;
import io.github.rakshitsharma0402.dataorbit.formats.api.SchemaQueries;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.ApiContract;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.CurrentSession;

/**
 * {@code /api/v2/workspaces/{workspaceId}/assets}: the catalog (book 4.3, 5.12, 5.13). Permissions
 * are checked by the catalog through {@code AccessControl}; this controller only translates HTTP.
 */
@RestController
@RequestMapping("/api/v2/workspaces/{workspaceId}")
public class CatalogController {

    private static final Set<String> SEARCH_PARAMETERS =
            Set.of("q", "tag", "type", "owner", "state", "createdFrom", "createdTo", "sort", "page", "size");
    private static final Set<String> VERSION_LIST_PARAMETERS = Set.of("state", "page", "size");

    private static final Set<String> UPLOAD_PARAMETERS = Set.of("format", "delimiter", "comments");

    private final AssetCommands assets;
    private final AssetVersionCommands versions;
    private final CatalogQueries queries;
    private final VersionUploads uploads;
    private final SchemaQueries schemas;

    public CatalogController(AssetCommands assets, AssetVersionCommands versions, CatalogQueries queries,
            VersionUploads uploads, SchemaQueries schemas) {
        this.assets = assets;
        this.versions = versions;
        this.queries = queries;
        this.uploads = uploads;
        this.schemas = schemas;
    }

    /**
     * Searches the workspace's assets by name and description ({@code q}), tag, type, owner, state and
     * creation time. Sort by {@code name}, {@code createdAt} or {@code updatedAt} with {@code ,asc} or
     * {@code ,desc}; default {@code updatedAt,desc}. Permission asset.read.
     */
    @ApiContract(permission = "asset.read", errors = {"INVALID_REQUEST", "WORKSPACE_NOT_FOUND"})
    @GetMapping("/assets")
    public PageBody<Asset> search(@PathVariable String workspaceId, @RequestParam(required = false) String q,
            @RequestParam(required = false) String tag, @RequestParam(required = false) String type,
            @RequestParam(required = false) String owner, @RequestParam(required = false) String state,
            @RequestParam(required = false) String createdFrom, @RequestParam(required = false) String createdTo,
            @RequestParam(required = false) String sort, @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size, HttpServletRequest request) {
        rejectUnknownParameters(request, SEARCH_PARAMETERS);
        AssetFilter filter = new AssetFilter(q, tag, type == null ? null : enumParam("type", type, AssetType.class),
                owner == null ? null : accountParam("owner", owner),
                state == null ? AssetState.ACTIVE : enumParam("state", state, AssetState.class),
                instantParam("createdFrom", createdFrom), instantParam("createdTo", createdTo), sort(sort));
        return PageBody.of(queries.search(context(request, workspaceId), filter, Paging.of(page, size)).map(Asset::of));
    }

    /** Registers an asset. Permission asset.write. */
    @ApiContract(permission = "asset.write", success = 201,
            errors = {"INVALID_REQUEST", "FORBIDDEN", "WORKSPACE_NOT_FOUND", "ASSET_NAME_TAKEN"})
    @PostMapping("/assets")
    public ResponseEntity<Asset> create(@PathVariable String workspaceId, @RequestBody CreateAssetRequest create,
            HttpServletRequest request) {
        AccountId owner = create.ownerAccountId() == null ? null : accountField("ownerAccountId", create.ownerAccountId());
        AssetView created = assets.register(context(request, workspaceId), new NewAsset(create.name(),
                create.type() == null ? AssetType.DATASET : create.type(), create.description(), owner, create.tags()));
        return ResponseEntity.created(URI.create("/api/v2/workspaces/" + workspaceId + "/assets/" + created.assetId()))
                .eTag(ETags.of(created.updatedAt()))
                .body(Asset.of(created));
    }

    /** One asset, live or deleted, with its {@code ETag}. Permission asset.read. */
    @ApiContract(permission = "asset.read", errors = {"INVALID_REQUEST", "WORKSPACE_NOT_FOUND", "ASSET_NOT_FOUND"})
    @GetMapping("/assets/{assetId}")
    public ResponseEntity<Asset> find(@PathVariable String workspaceId, @PathVariable String assetId,
            HttpServletRequest request) {
        AssetView asset = queries.findAsset(context(request, workspaceId), assetInPath(assetId));
        return ResponseEntity.ok().eTag(ETags.of(asset.updatedAt())).body(Asset.of(asset));
    }

    /**
     * Changes name, description, owner or tags (JSON Merge Patch). Needs {@code If-Match} with the
     * asset's {@code ETag}. Permission asset.write.
     */
    @ApiContract(permission = "asset.write", errors = {"INVALID_REQUEST", "FORBIDDEN", "WORKSPACE_NOT_FOUND",
            "ASSET_NOT_FOUND", "ASSET_NAME_TAKEN", "STALE_RESOURCE", "PRECONDITION_REQUIRED"})
    @PatchMapping(path = "/assets/{assetId}", consumes = {"application/merge-patch+json", MediaType.APPLICATION_JSON_VALUE})
    public ResponseEntity<Asset> update(@PathVariable String workspaceId, @PathVariable String assetId,
            @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) String ifMatch,
            @RequestBody UpdateAssetRequest change, HttpServletRequest request) {
        AssetId id = assetInPath(assetId);
        if (ifMatch == null) {
            throw new CatalogException(KernelErrors.PRECONDITION_REQUIRED,
                    "Send If-Match with the asset's ETag to change it.", ResourceRef.of("ASSET", id));
        }
        Instant expected = ETags.parse(ifMatch).orElseThrow(() -> new CatalogException(KernelErrors.STALE_RESOURCE,
                "The asset changed since it was read. Reload it and try again.", ResourceRef.of("ASSET", id)));
        if (change.nameSet() && change.name() == null) {
            throw InvalidRequestException.field("name", "REQUIRED", "name cannot be removed.");
        }
        if (change.tagsSet() && change.tags() == null) {
            throw InvalidRequestException.field("tags", "REQUIRED", "Send an empty list to remove every tag.");
        }
        AssetChange assetChange = new AssetChange(
                change.nameSet() ? change.name() : null,
                change.descriptionSet() ? Optional.ofNullable(change.description()) : null,
                change.ownerSet() ? Optional.ofNullable(change.ownerAccountId() == null ? null
                        : accountField("ownerAccountId", change.ownerAccountId())) : null,
                change.tagsSet() ? change.tags() : null);
        AssetView updated = assets.update(context(request, workspaceId), id, expected, assetChange);
        return ResponseEntity.ok().eTag(ETags.of(updated.updatedAt())).body(Asset.of(updated));
    }

    /**
     * Requests deletion of the asset and all its available versions. Their bytes stay until
     * {@code purgeAfter}. Permission asset.delete.
     */
    @ApiContract(permission = "asset.delete", success = 202, errors = {"INVALID_REQUEST", "FORBIDDEN",
            "WORKSPACE_NOT_FOUND", "ASSET_NOT_FOUND", "VERSION_IN_USE"})
    @DeleteMapping("/assets/{assetId}")
    public ResponseEntity<Deletion> delete(@PathVariable String workspaceId, @PathVariable String assetId,
            HttpServletRequest request) {
        return ResponseEntity.accepted()
                .body(Deletion.of(assets.requestDeletion(context(request, workspaceId), assetInPath(assetId))));
    }

    /**
     * The asset's versions, newest first. {@code state} is a comma-separated list of {@code AVAILABLE},
     * {@code DELETED} and {@code PURGED}; default {@code AVAILABLE}. Permission asset.read.
     */
    @ApiContract(permission = "asset.read", errors = {"INVALID_REQUEST", "WORKSPACE_NOT_FOUND", "ASSET_NOT_FOUND"})
    @GetMapping("/assets/{assetId}/versions")
    public PageBody<AssetVersion> versions(@PathVariable String workspaceId, @PathVariable String assetId,
            @RequestParam(required = false) String state, @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size, HttpServletRequest request) {
        rejectUnknownParameters(request, VERSION_LIST_PARAMETERS);
        List<VersionState> states = new ArrayList<>();
        if (state == null) {
            states.add(VersionState.AVAILABLE);
        } else {
            for (String part : state.split(",", -1)) {
                states.add(enumParam("state", part.strip(), VersionState.class));
            }
        }
        return PageBody.of(queries.versions(context(request, workspaceId), assetInPath(assetId), states,
                Paging.of(page, size)).map(AssetVersion::of));
    }

    /**
     * Uploads a new version: the request body is the file's bytes ({@code application/octet-stream}),
     * {@code format} is {@code csv}, {@code json}, {@code jsonl} or {@code parquet}, and for CSV
     * {@code delimiter} ({@code ,} {@code ;} {@code |} {@code tab}) and {@code comments} ({@code none},
     * {@code hash}) declare the dialect. An optional {@code X-Content-SHA256} is compared with the
     * stored bytes. Content that does not match its format gets {@code 422 CONTENT_INVALID} with a
     * bounded {@code issues} list. Permission asset.write.
     */
    @ApiContract(permission = "asset.write", success = 201, errors = {"INVALID_REQUEST", "FORBIDDEN",
            "WORKSPACE_NOT_FOUND", "ASSET_NOT_FOUND", "FORMAT_NOT_SUPPORTED", "CONTENT_TOO_LARGE", "CONTENT_INVALID",
            "CONTENT_CHECKSUM_MISMATCH", "SERVICE_UNAVAILABLE"})
    @PostMapping(path = "/assets/{assetId}/versions", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public ResponseEntity<AssetVersion> upload(@PathVariable String workspaceId, @PathVariable String assetId,
            @RequestParam String format, @RequestParam(required = false) String delimiter,
            @RequestParam(required = false) String comments,
            @RequestHeader(name = "X-Content-SHA256", required = false) String sha256,
            HttpServletRequest request) throws IOException {
        rejectUnknownParameters(request, UPLOAD_PARAMETERS);
        java.util.Map<String, String> options = new java.util.LinkedHashMap<>();
        if (delimiter != null) {
            options.put("delimiter", delimiter);
        }
        if (comments != null) {
            options.put("comments", comments);
        }
        if (sha256 != null && !sha256.matches("[0-9a-fA-F]{64}")) {
            throw InvalidRequestException.field("X-Content-SHA256", "INVALID",
                    "X-Content-SHA256 must be 64 hexadecimal characters.");
        }
        AssetId id = assetInPath(assetId);
        VersionView created = uploads.upload(context(request, workspaceId), id,
                new VersionUpload(format, options, sha256 == null ? null : sha256.toLowerCase(java.util.Locale.ROOT)),
                request.getInputStream());
        return ResponseEntity.created(URI.create("/api/v2/workspaces/" + workspaceId + "/assets/" + assetId
                        + "/versions/" + created.versionNumber()))
                .body(AssetVersion.of(created));
    }

    /**
     * A version's schema: its fields in order, and what changed from the previous version's schema
     * ({@code change} is {@code null} for the first version or when the schema is the same).
     * Permission asset.read.
     */
    @ApiContract(permission = "asset.read", errors = {"INVALID_REQUEST", "WORKSPACE_NOT_FOUND", "ASSET_NOT_FOUND",
            "ASSET_VERSION_NOT_FOUND"})
    @GetMapping("/assets/{assetId}/versions/{versionNumber}/schema")
    public VersionSchema schema(@PathVariable String workspaceId, @PathVariable String assetId,
            @PathVariable String versionNumber, HttpServletRequest request) {
        AssetId id = assetInPath(assetId);
        WorkspaceContext context = context(request, workspaceId);
        VersionView version = queries.findVersion(context, id, versionInPath(id, versionNumber));
        if (version.schemaId() == null) {
            throw new CatalogException(CatalogErrors.ASSET_VERSION_NOT_FOUND, "The version has no recorded schema.",
                    ResourceRef.of("ASSET_VERSION", version.versionId()));
        }
        RegisteredSchema schema = schemas.find(context, version.schemaId()).orElseThrow();
        SchemaChangeBody change = schemas.changeTo(context, version.versionId().value())
                .map(c -> SchemaChangeBody.of(queries.findVersion(context,
                        new io.github.rakshitsharma0402.dataorbit.kernel.api.AssetVersionId(c.fromVersionId()))
                        .map(VersionView::versionNumber).orElse(0), c.summary()))
                .orElse(null);
        return VersionSchema.of(schema, change);
    }

    /** One version, in any state. Permission asset.read. */
    @ApiContract(permission = "asset.read", errors = {"INVALID_REQUEST", "WORKSPACE_NOT_FOUND", "ASSET_NOT_FOUND",
            "ASSET_VERSION_NOT_FOUND"})
    @GetMapping("/assets/{assetId}/versions/{versionNumber}")
    public AssetVersion version(@PathVariable String workspaceId, @PathVariable String assetId,
            @PathVariable String versionNumber, HttpServletRequest request) {
        AssetId id = assetInPath(assetId);
        return AssetVersion.of(queries.findVersion(context(request, workspaceId), id, versionInPath(id, versionNumber)));
    }

    /** Requests deletion of one version; its bytes stay until {@code purgeAfter}. Permission asset.delete. */
    @ApiContract(permission = "asset.delete", success = 202, errors = {"INVALID_REQUEST", "FORBIDDEN",
            "WORKSPACE_NOT_FOUND", "ASSET_NOT_FOUND", "ASSET_VERSION_NOT_FOUND", "VERSION_IN_USE"})
    @DeleteMapping("/assets/{assetId}/versions/{versionNumber}")
    public ResponseEntity<Deletion> deleteVersion(@PathVariable String workspaceId, @PathVariable String assetId,
            @PathVariable String versionNumber, HttpServletRequest request) {
        AssetId id = assetInPath(assetId);
        return ResponseEntity.accepted().body(Deletion.of(
                versions.requestDeletion(context(request, workspaceId), id, versionInPath(id, versionNumber))));
    }

    /**
     * Streams an available version's bytes as an attachment with a safe filename and its SHA-256 in
     * {@code X-Content-SHA256}. Permission asset.read.
     */
    @ApiContract(permission = "asset.read", errors = {"INVALID_REQUEST", "WORKSPACE_NOT_FOUND", "ASSET_NOT_FOUND",
            "ASSET_VERSION_NOT_FOUND", "VERSION_NOT_DOWNLOADABLE", "SERVICE_UNAVAILABLE"})
    @GetMapping(path = "/assets/{assetId}/versions/{versionNumber}/content",
            produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public ResponseEntity<StreamingResponseBody> content(@PathVariable String workspaceId,
            @PathVariable String assetId, @PathVariable String versionNumber, HttpServletRequest request) {
        AssetId id = assetInPath(assetId);
        VersionContent content = queries.openContent(context(request, workspaceId), id, versionInPath(id, versionNumber));
        StreamingResponseBody body = out -> copy(content, out);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(content.sizeBytes())
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(content.filename()).build().toString())
                .header("X-Content-SHA256", content.sha256())
                .header("X-Content-Type-Options", "nosniff")
                .body(body);
    }

    /** The tag names used by live assets of the workspace. Permission asset.read. */
    @ApiContract(permission = "asset.read", errors = {"INVALID_REQUEST", "WORKSPACE_NOT_FOUND"})
    @GetMapping("/asset-tags")
    public ListBody<String> tags(@PathVariable String workspaceId, HttpServletRequest request) {
        return new ListBody<>(queries.tags(context(request, workspaceId)));
    }

    private static void copy(VersionContent content, OutputStream out) throws IOException {
        try (VersionContent open = content; InputStream in = open.stream()) {
            in.transferTo(out);
        }
    }

    // --- Parameters ----------------------------------------------------------------------------

    private static WorkspaceContext context(HttpServletRequest request, String workspaceId) {
        return CurrentSession.workspace(request, Ids.workspaceInPath(workspaceId));
    }

    static AssetId assetInPath(String text) {
        try {
            return AssetId.parse(text);
        } catch (IllegalArgumentException e) {
            throw new CatalogException(CatalogErrors.ASSET_NOT_FOUND, "The asset does not exist.", null);
        }
    }

    private static int versionInPath(AssetId assetId, String text) {
        try {
            int number = Integer.parseInt(text);
            if (number > 0 && Integer.toString(number).equals(text)) {
                return number;
            }
        } catch (NumberFormatException e) {
            // falls through
        }
        throw new CatalogException(CatalogErrors.ASSET_VERSION_NOT_FOUND, "The asset has no such version.",
                ResourceRef.of("ASSET", assetId));
    }

    private static void rejectUnknownParameters(HttpServletRequest request, Set<String> allowed) {
        for (String name : request.getParameterMap().keySet()) {
            if (!allowed.contains(name)) {
                throw InvalidRequestException.field(name, "UNKNOWN", "Unknown query parameter " + safe(name) + ".");
            }
        }
    }

    private static String safe(String name) {
        String cleaned = name.replaceAll("[^A-Za-z0-9_.-]", "");
        return cleaned.length() > 40 ? cleaned.substring(0, 40) : cleaned;
    }

    private static <E extends Enum<E>> E enumParam(String name, String value, Class<E> type) {
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException e) {
            throw InvalidRequestException.field(name, "INVALID", name + " has an unknown value.");
        }
    }

    private static AccountId accountParam(String name, String value) {
        try {
            return AccountId.parse(value);
        } catch (IllegalArgumentException e) {
            throw InvalidRequestException.field(name, "INVALID", name + " must be a UUID.");
        }
    }

    private static AccountId accountField(String name, String value) {
        return accountParam(name, value);
    }

    private static Instant instantParam(String name, String value) {
        if (value == null) {
            return null;
        }
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException e) {
            throw InvalidRequestException.field(name, "INVALID", name + " must be an RFC 3339 instant in UTC.");
        }
    }

    private static AssetSort sort(String sort) {
        if (sort == null) {
            return AssetSort.UPDATED_DESC;
        }
        return switch (sort.toLowerCase(Locale.ROOT)) {
            case "name", "name,asc" -> AssetSort.NAME_ASC;
            case "name,desc" -> AssetSort.NAME_DESC;
            case "createdat", "createdat,asc" -> AssetSort.CREATED_ASC;
            case "createdat,desc" -> AssetSort.CREATED_DESC;
            case "updatedat", "updatedat,asc" -> AssetSort.UPDATED_ASC;
            case "updatedat,desc" -> AssetSort.UPDATED_DESC;
            default -> throw InvalidRequestException.field("sort", "INVALID",
                    "sort must be name, createdAt or updatedAt, with ,asc or ,desc.");
        };
    }
}
