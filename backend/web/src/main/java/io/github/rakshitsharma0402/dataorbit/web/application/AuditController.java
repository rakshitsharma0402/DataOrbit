package io.github.rakshitsharma0402.dataorbit.web.application;

import io.github.rakshitsharma0402.dataorbit.governance.api.AuditFilter;
import io.github.rakshitsharma0402.dataorbit.governance.api.AuditQueries;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.InvalidRequestException;
import io.github.rakshitsharma0402.dataorbit.web.application.ApiDtos.ListBody;
import io.github.rakshitsharma0402.dataorbit.web.application.AuditDtos.AuditRecordPage;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.ApiContract;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.CurrentSession;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.Set;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The audit log (#121, specification 02, section 2.11): a workspace's records for its administrators
 * ({@code audit.read}) and the platform records (sign-in, sessions and accounts) for
 * platform administrators. Both are newest first and filter by actor, action, resource and time;
 * {@code afterSequence} with the returned {@code nextSequence} follows the log.
 */
@RestController
public class AuditController {

    private static final Set<String> LIST_PARAMETERS = Set.of("actor", "action", "resourceType", "resourceId",
            "from", "to", "afterSequence", "page", "size");
    private static final int MAX_TEXT = 200;

    private final AuditQueries queries;

    public AuditController(AuditQueries queries) {
        this.queries = queries;
    }

    /** The workspace's audit records, newest first. Permission audit.read (workspace administrators). */
    @ApiContract(permission = "audit.read", errors = {"INVALID_REQUEST", "FORBIDDEN", "WORKSPACE_NOT_FOUND"})
    @GetMapping("/api/v2/workspaces/{workspaceId}/audit-log")
    public AuditRecordPage list(@PathVariable String workspaceId, @RequestParam(required = false) String actor,
            @RequestParam(required = false) String action, @RequestParam(required = false) String resourceType,
            @RequestParam(required = false) String resourceId, @RequestParam(required = false) String from,
            @RequestParam(required = false) String to, @RequestParam(required = false) String afterSequence,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size,
            HttpServletRequest request) {
        Params.rejectUnknown(request, LIST_PARAMETERS);
        AuditFilter filter = filter(actor, action, resourceType, resourceId, from, to, afterSequence);
        return AuditRecordPage.of(queries.list(CurrentSession.workspace(request, Ids.workspaceInPath(workspaceId)),
                filter, Paging.of(page, size)));
    }

    /** The platform audit records, newest first. Platform administrators only. */
    @ApiContract(permission = "platform.admin", errors = {"INVALID_REQUEST", "FORBIDDEN"})
    @GetMapping("/api/v2/audit-log")
    public AuditRecordPage listPlatform(@RequestParam(required = false) String actor,
            @RequestParam(required = false) String action, @RequestParam(required = false) String resourceType,
            @RequestParam(required = false) String resourceId, @RequestParam(required = false) String from,
            @RequestParam(required = false) String to, @RequestParam(required = false) String afterSequence,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size,
            HttpServletRequest request) {
        Params.rejectUnknown(request, LIST_PARAMETERS);
        AuditFilter filter = filter(actor, action, resourceType, resourceId, from, to, afterSequence);
        return AuditRecordPage.of(queries.listPlatform(CurrentSession.account(request), filter,
                Paging.of(page, size)));
    }

    /** The audited actions, for filters. Needs a session. */
    @ApiContract
    @GetMapping("/api/v2/audit-actions")
    public ListBody<String> actions() {
        return new ListBody<>(queries.actions());
    }

    private static AuditFilter filter(String actor, String action, String resourceType, String resourceId,
            String from, String to, String afterSequence) {
        AccountId account = null;
        if (actor != null) {
            try {
                account = AccountId.parse(actor);
            } catch (IllegalArgumentException e) {
                throw InvalidRequestException.field("actor", "INVALID", "actor must be an account ID.");
            }
        }
        Instant start = Params.instant("from", from);
        Instant end = Params.instant("to", to);
        if (start != null && end != null && !start.isBefore(end)) {
            throw InvalidRequestException.field("to", "OUT_OF_RANGE", "to must be after from.");
        }
        long after = 0;
        if (afterSequence != null) {
            try {
                after = Long.parseLong(afterSequence);
            } catch (NumberFormatException e) {
                after = -1;
            }
            if (after < 0) {
                throw InvalidRequestException.field("afterSequence", "INVALID",
                        "afterSequence must be a whole number, 0 or more.");
            }
        }
        return new AuditFilter(account, text("action", action), text("resourceType", resourceType),
                text("resourceId", resourceId), start, end, after);
    }

    private static String text(String name, String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        if (trimmed.isEmpty() || trimmed.length() > MAX_TEXT) {
            throw InvalidRequestException.field(name, "INVALID", name + " must be 1 to " + MAX_TEXT + " characters.");
        }
        return trimmed;
    }
}
