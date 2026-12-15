package io.github.rakshitsharma0402.dataorbit.web.application;

import io.github.rakshitsharma0402.dataorbit.kernel.api.InvalidRequestException;
import io.github.rakshitsharma0402.dataorbit.observability.api.Overview;
import io.github.rakshitsharma0402.dataorbit.observability.api.OverviewQueries;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.ApiContract;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.CurrentSession;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The workspace overview (#122, book 5.16): assets, versions and storage use over all time, and
 * ingestion, job and quality outcomes over the last {@code days} UTC days (default 7, at most 90),
 * from the overview projection, with the application's health. Recent ingestions and failed jobs are
 * read from their own list endpoints.
 */
@RestController
public class OverviewController {

    private static final Set<String> PARAMETERS = Set.of("days");

    private final OverviewQueries queries;

    public OverviewController(OverviewQueries queries) {
        this.queries = queries;
    }

    /** The overview. Permission workspace.read. */
    @ApiContract(permission = "workspace.read", errors = {"INVALID_REQUEST", "WORKSPACE_NOT_FOUND"})
    @GetMapping("/api/v2/workspaces/{workspaceId}/overview")
    public Overview overview(@PathVariable String workspaceId, @RequestParam(required = false) String days,
            HttpServletRequest request) {
        Params.rejectUnknown(request, PARAMETERS);
        int window = OverviewQueries.DEFAULT_DAYS;
        if (days != null) {
            try {
                window = Integer.parseInt(days);
            } catch (NumberFormatException e) {
                throw InvalidRequestException.field("days", "INVALID", "days must be a whole number.");
            }
        }
        return queries.overview(CurrentSession.workspace(request, Ids.workspaceInPath(workspaceId)), window);
    }
}
