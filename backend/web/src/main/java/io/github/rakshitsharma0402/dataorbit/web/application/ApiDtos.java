package io.github.rakshitsharma0402.dataorbit.web.application;

import java.time.Instant;
import java.util.List;

import io.github.rakshitsharma0402.dataorbit.identity.api.AccountView;
import io.github.rakshitsharma0402.dataorbit.identity.api.MemberView;
import io.github.rakshitsharma0402.dataorbit.identity.api.Role;
import io.github.rakshitsharma0402.dataorbit.identity.api.WorkspaceView;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Page;

/** Request and response bodies of the {@code /api/v2} identity endpoints (specification 05, section 2.3). */
public final class ApiDtos {

    private ApiDtos() {
    }

    /** {@code POST /api/v2/session}. */
    public record LoginRequest(String username, String password) {
        @Override
        public String toString() {
            return "LoginRequest[username=" + username + "]";
        }
    }

    /** {@code POST /api/v2/session/password}. */
    public record PasswordChangeRequest(String currentPassword, String newPassword) {
        @Override
        public String toString() {
            return "PasswordChangeRequest";
        }
    }

    /** {@code POST /api/v2/accounts}. */
    public record CreateAccountRequest(String username, String displayName, String password, Boolean platformAdmin) {
        @Override
        public String toString() {
            return "CreateAccountRequest[username=" + username + "]";
        }
    }

    /** {@code POST /api/v2/workspaces}. */
    public record CreateWorkspaceRequest(String slug, String name) {
    }

    /** {@code POST /api/v2/workspaces/{workspaceId}/members}. */
    public record AddMemberRequest(String accountId, Role role) {
    }

    /** {@code POST /api/v2/workspaces/{workspaceId}/members/{accountId}/role}. */
    public record ChangeRoleRequest(Role role) {
    }

    /** An account. */
    public record Account(String accountId, String username, String displayName, boolean platformAdmin,
            boolean active, Instant createdAt) {
        static Account of(AccountView view) {
            return new Account(view.accountId().toString(), view.username(), view.displayName(), view.platformAdmin(),
                    view.active(), view.createdAt());
        }
    }

    /** A workspace with the caller's role. */
    public record Workspace(String workspaceId, String slug, String name, boolean isDefault, Role role) {
        static Workspace of(WorkspaceView view) {
            return new Workspace(view.workspaceId().toString(), view.slug(), view.name(), view.isDefault(), view.role());
        }
    }

    /** A member of a workspace. */
    public record Member(String accountId, String username, String displayName, Role role, boolean active) {
        static Member of(MemberView view) {
            return new Member(view.accountId().toString(), view.username(), view.displayName(), view.role(), view.active());
        }
    }

    /** {@code GET /api/v2/session}: the signed-in account, its workspaces and the CSRF token. */
    public record Session(Account account, List<Workspace> workspaces, String csrfToken, Instant expiresAt) {
    }

    /** A page of items (specification 05, section 2.4). */
    public record PageBody<T>(List<T> items, Page.Metadata page) {
        static <T> PageBody<T> of(Page<T> page) {
            return new PageBody<>(page.items(), page.page());
        }
    }

    /** A list of items that is not paged (a caller's workspaces are few). */
    public record ListBody<T>(List<T> items) {
    }
}
