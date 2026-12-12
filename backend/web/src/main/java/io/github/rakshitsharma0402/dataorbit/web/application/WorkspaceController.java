package io.github.rakshitsharma0402.dataorbit.web.application;

import java.net.URI;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.github.rakshitsharma0402.dataorbit.identity.api.MemberView;
import io.github.rakshitsharma0402.dataorbit.identity.api.MembershipCommands;
import io.github.rakshitsharma0402.dataorbit.identity.api.MembershipQueries;
import io.github.rakshitsharma0402.dataorbit.identity.api.WorkspaceCommands;
import io.github.rakshitsharma0402.dataorbit.identity.api.WorkspaceQueries;
import io.github.rakshitsharma0402.dataorbit.identity.api.WorkspaceView;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.InvalidRequestException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.web.application.ApiDtos.AddMemberRequest;
import io.github.rakshitsharma0402.dataorbit.web.application.ApiDtos.ChangeRoleRequest;
import io.github.rakshitsharma0402.dataorbit.web.application.ApiDtos.CreateWorkspaceRequest;
import io.github.rakshitsharma0402.dataorbit.web.application.ApiDtos.ListBody;
import io.github.rakshitsharma0402.dataorbit.web.application.ApiDtos.Member;
import io.github.rakshitsharma0402.dataorbit.web.application.ApiDtos.PageBody;
import io.github.rakshitsharma0402.dataorbit.web.application.ApiDtos.Workspace;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.ApiContract;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.CurrentSession;

/**
 * {@code /api/v2/workspaces}: the caller's workspaces and their members. Permissions are checked by
 * the identity services through {@code AccessControl}; this controller never checks a role.
 */
@RestController
@RequestMapping("/api/v2/workspaces")
public class WorkspaceController {

    private final WorkspaceCommands workspaceCommands;
    private final WorkspaceQueries workspaceQueries;
    private final MembershipCommands membershipCommands;
    private final MembershipQueries membershipQueries;

    public WorkspaceController(WorkspaceCommands workspaceCommands, WorkspaceQueries workspaceQueries,
            MembershipCommands membershipCommands, MembershipQueries membershipQueries) {
        this.workspaceCommands = workspaceCommands;
        this.workspaceQueries = workspaceQueries;
        this.membershipCommands = membershipCommands;
        this.membershipQueries = membershipQueries;
    }

    /** The caller's workspaces with its role in each. Errors: 401. */
    @ApiContract
    @GetMapping
    public ListBody<Workspace> mine(HttpServletRequest request) {
        return new ListBody<>(workspaceQueries.listForAccount(CurrentSession.account(request)).stream()
                .map(Workspace::of).toList());
    }

    /** Creates a workspace; the caller becomes its administrator. Platform administrators only. Errors: 400, 401, 403, 409. */
    @ApiContract(permission = "platform.admin", success = 201, errors = {"INVALID_REQUEST", "FORBIDDEN", "WORKSPACE_SLUG_TAKEN"})
    @PostMapping
    public ResponseEntity<Workspace> create(@RequestBody CreateWorkspaceRequest create, HttpServletRequest request) {
        WorkspaceView created = workspaceCommands.create(CurrentSession.account(request), create.slug(), create.name(),
                CurrentSession.correlationId(request));
        return ResponseEntity.created(URI.create("/api/v2/workspaces/" + created.workspaceId()))
                .body(Workspace.of(created));
    }

    /** One workspace. Permission workspace.read. Errors: 401, 404 WORKSPACE_NOT_FOUND. */
    @ApiContract(permission = "workspace.read", errors = {"INVALID_REQUEST", "WORKSPACE_NOT_FOUND"})
    @GetMapping("/{workspaceId}")
    public Workspace find(@PathVariable String workspaceId, HttpServletRequest request) {
        return Workspace.of(workspaceQueries.find(context(request, workspaceId)));
    }

    /** The workspace's members. Permission workspace.read. Errors: 400, 401, 404. */
    @ApiContract(permission = "workspace.read", errors = {"INVALID_REQUEST", "WORKSPACE_NOT_FOUND"})
    @GetMapping("/{workspaceId}/members")
    public PageBody<Member> members(@PathVariable String workspaceId, @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size, HttpServletRequest request) {
        return PageBody.of(membershipQueries.members(context(request, workspaceId), Paging.of(page, size))
                .map(Member::of));
    }

    /** Adds a member. Permission members.manage. Errors: 400, 401, 403, 404, 409 MEMBERSHIP_EXISTS. */
    @ApiContract(permission = "members.manage", success = 201, errors = {"INVALID_REQUEST", "FORBIDDEN", "WORKSPACE_NOT_FOUND", "ACCOUNT_NOT_FOUND", "MEMBERSHIP_EXISTS"})
    @PostMapping("/{workspaceId}/members")
    public ResponseEntity<Member> addMember(@PathVariable String workspaceId, @RequestBody AddMemberRequest add,
            HttpServletRequest request) {
        if (add.role() == null) {
            throw InvalidRequestException.field("role", "REQUIRED", "role is required.");
        }
        AccountId account = Ids.accountInBody("accountId", add.accountId());
        MemberView member = membershipCommands.add(context(request, workspaceId), account, add.role());
        return ResponseEntity.created(URI.create("/api/v2/workspaces/" + workspaceId + "/members/" + account))
                .body(Member.of(member));
    }

    /** Changes a member's role. Permission members.manage. Errors: 400, 401, 403, 404, 409 LAST_ADMINISTRATOR. */
    @ApiContract(permission = "members.manage", errors = {"INVALID_REQUEST", "FORBIDDEN", "WORKSPACE_NOT_FOUND", "MEMBERSHIP_NOT_FOUND", "LAST_ADMINISTRATOR"})
    @PostMapping("/{workspaceId}/members/{accountId}/role")
    public Member changeRole(@PathVariable String workspaceId, @PathVariable String accountId,
            @RequestBody ChangeRoleRequest change, HttpServletRequest request) {
        if (change.role() == null) {
            throw InvalidRequestException.field("role", "REQUIRED", "role is required.");
        }
        return Member.of(membershipCommands.changeRole(context(request, workspaceId), Ids.accountInPath(accountId),
                change.role()));
    }

    /** Removes a member. Permission members.manage. Errors: 401, 403, 404, 409 LAST_ADMINISTRATOR. */
    @ApiContract(permission = "members.manage", success = 204, errors = {"INVALID_REQUEST", "FORBIDDEN", "WORKSPACE_NOT_FOUND", "MEMBERSHIP_NOT_FOUND", "LAST_ADMINISTRATOR"})
    @DeleteMapping("/{workspaceId}/members/{accountId}")
    public ResponseEntity<Void> removeMember(@PathVariable String workspaceId, @PathVariable String accountId,
            HttpServletRequest request) {
        membershipCommands.remove(context(request, workspaceId), Ids.accountInPath(accountId));
        return ResponseEntity.noContent().build();
    }

    private static WorkspaceContext context(HttpServletRequest request, String workspaceId) {
        return CurrentSession.workspace(request, Ids.workspaceInPath(workspaceId));
    }
}
