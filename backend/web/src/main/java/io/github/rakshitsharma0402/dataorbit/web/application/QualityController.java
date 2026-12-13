package io.github.rakshitsharma0402.dataorbit.web.application;

import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetState;
import io.github.rakshitsharma0402.dataorbit.catalog.api.AssetView;
import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogErrors;
import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogException;
import io.github.rakshitsharma0402.dataorbit.catalog.api.CatalogQueries;
import io.github.rakshitsharma0402.dataorbit.catalog.api.VersionView;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AssetId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.InvalidRequestException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ResourceRef;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.quality.api.QualityErrors;
import io.github.rakshitsharma0402.dataorbit.quality.api.QualityException;
import io.github.rakshitsharma0402.dataorbit.quality.api.QualityQueries;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleDefinition;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleSetCommands;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleSeverity;
import io.github.rakshitsharma0402.dataorbit.quality.api.RuleType;
import io.github.rakshitsharma0402.dataorbit.web.application.ApiDtos.ListBody;
import io.github.rakshitsharma0402.dataorbit.web.application.QualityDtos.QualityReport;
import io.github.rakshitsharma0402.dataorbit.web.application.QualityDtos.QualityRule;
import io.github.rakshitsharma0402.dataorbit.web.application.QualityDtos.QualityRules;
import io.github.rakshitsharma0402.dataorbit.web.application.QualityDtos.QualityRulesRequest;
import io.github.rakshitsharma0402.dataorbit.web.application.QualityDtos.VersionProfile;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.ApiContract;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.CurrentSession;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Quality rules of an asset, and the quality reports and profile of its versions (book 5.6). Reports
 * and profiles are written by ingestion; this controller only reads them.
 */
@RestController
@RequestMapping(path = "/api/v2/workspaces/{workspaceId}/assets/{assetId}", produces = MediaType.APPLICATION_JSON_VALUE)
public class QualityController {

    private final RuleSetCommands rules;
    private final QualityQueries quality;
    private final CatalogQueries catalog;

    public QualityController(RuleSetCommands rules, QualityQueries quality, CatalogQueries catalog) {
        this.rules = rules;
        this.quality = quality;
        this.catalog = catalog;
    }

    /** The asset's current quality rules. Permission quality.read. */
    @ApiContract(permission = "quality.read", errors = {"INVALID_REQUEST", "WORKSPACE_NOT_FOUND", "ASSET_NOT_FOUND"})
    @GetMapping("/quality-rules")
    public QualityRules currentRules(@PathVariable String workspaceId, @PathVariable String assetId,
            HttpServletRequest request) {
        WorkspaceContext context = context(request, workspaceId);
        AssetId id = liveAsset(context, assetId);
        return quality.currentRuleSet(context, id).map(QualityRules::of).orElseGet(QualityRules::none);
    }

    /**
     * Replaces the asset's rules with a new revision, used by the asset's next ingestions. At most 50
     * rules, at most 3 of type UNIQUE. Permission asset.write.
     */
    @ApiContract(permission = "asset.write", errors = {"INVALID_REQUEST", "FORBIDDEN", "WORKSPACE_NOT_FOUND",
            "ASSET_NOT_FOUND"})
    @PutMapping(path = "/quality-rules", consumes = MediaType.APPLICATION_JSON_VALUE)
    public QualityRules defineRules(@PathVariable String workspaceId, @PathVariable String assetId,
            @RequestBody QualityRulesRequest body, HttpServletRequest request) {
        WorkspaceContext context = context(request, workspaceId);
        AssetId id = liveAsset(context, assetId);
        if (body.rules() == null) {
            throw InvalidRequestException.field("rules", "REQUIRED", "rules is required.");
        }
        List<RuleDefinition> definitions = new ArrayList<>(body.rules().size());
        for (int i = 0; i < body.rules().size(); i++) {
            definitions.add(definition(body.rules().get(i), "/rules/" + i));
        }
        return QualityRules.of(rules.define(context, id, definitions));
    }

    /** The version's quality reports, newest first. Permission quality.read. */
    @ApiContract(permission = "quality.read", errors = {"INVALID_REQUEST", "WORKSPACE_NOT_FOUND", "ASSET_NOT_FOUND",
            "ASSET_VERSION_NOT_FOUND"})
    @GetMapping("/versions/{versionNumber}/quality-reports")
    public ListBody<QualityReport> reports(@PathVariable String workspaceId, @PathVariable String assetId,
            @PathVariable String versionNumber, HttpServletRequest request) {
        WorkspaceContext context = context(request, workspaceId);
        VersionView version = version(context, assetId, versionNumber);
        return new ListBody<>(quality.reportsForVersion(context, version.versionId()).stream()
                .map(QualityReport::of).toList());
    }

    /** The version's basic profile: row count and per column empty count, minimum and maximum. */
    @ApiContract(permission = "quality.read", errors = {"INVALID_REQUEST", "WORKSPACE_NOT_FOUND", "ASSET_NOT_FOUND",
            "ASSET_VERSION_NOT_FOUND", "QUALITY_PROFILE_NOT_FOUND"})
    @GetMapping("/versions/{versionNumber}/profile")
    public VersionProfile profile(@PathVariable String workspaceId, @PathVariable String assetId,
            @PathVariable String versionNumber, HttpServletRequest request) {
        WorkspaceContext context = context(request, workspaceId);
        VersionView version = version(context, assetId, versionNumber);
        return quality.profile(context, version.versionId()).map(VersionProfile::of)
                .orElseThrow(() -> new QualityException(QualityErrors.QUALITY_PROFILE_NOT_FOUND,
                        "The version has no profile.", new ResourceRef("ASSET_VERSION", version.versionId().value())));
    }

    private static RuleDefinition definition(QualityRule rule, String at) {
        if (rule == null) {
            throw InvalidRequestException.field(at, "REQUIRED", "A rule is required.");
        }
        if (rule.type() == null) {
            throw InvalidRequestException.field(at + "/type", "REQUIRED", "The rule type is required.");
        }
        if (rule.ruleId() != null) {
            throw InvalidRequestException.field(at + "/ruleId", "NOT_ALLOWED", "Rule IDs are assigned by the server.");
        }
        RuleType type = enumField(at + "/type", rule.type(), RuleType.class);
        RuleSeverity severity = rule.severity() == null ? RuleSeverity.ERROR
                : enumField(at + "/severity", rule.severity(), RuleSeverity.class);
        return new RuleDefinition(type, rule.column(), rule.min(), rule.max(), rule.pattern(), rule.values(), severity);
    }

    private static <E extends Enum<E>> E enumField(String field, String value, Class<E> type) {
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException e) {
            throw InvalidRequestException.field(field, "INVALID", "The value is not one of the allowed ones.");
        }
    }

    private AssetId liveAsset(WorkspaceContext context, String assetId) {
        AssetId id = CatalogController.assetInPath(assetId);
        AssetView asset = catalog.findAsset(context, id);
        if (asset.state() != AssetState.ACTIVE) {
            throw new CatalogException(CatalogErrors.ASSET_NOT_FOUND, "The asset does not exist.", null);
        }
        return id;
    }

    private VersionView version(WorkspaceContext context, String assetId, String versionNumber) {
        AssetId id = CatalogController.assetInPath(assetId);
        return catalog.findVersion(context, id, CatalogController.versionInPath(id, versionNumber));
    }

    private static WorkspaceContext context(HttpServletRequest request, String workspaceId) {
        return CurrentSession.workspace(request, Ids.workspaceInPath(workspaceId));
    }
}
