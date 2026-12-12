package io.github.rakshitsharma0402.dataorbit.identity.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import io.github.rakshitsharma0402.dataorbit.identity.api.AccountView;
import io.github.rakshitsharma0402.dataorbit.identity.api.MemberView;
import io.github.rakshitsharma0402.dataorbit.identity.api.Role;
import io.github.rakshitsharma0402.dataorbit.identity.api.WorkspaceView;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;

/**
 * Persistence of the identity tables. Every method runs in the caller's transaction; conditional
 * updates return whether exactly one row changed.
 */
public interface IdentityRepository {

    /** An account row with its password hash, for sign-in only. */
    record StoredAccount(AccountView view, String passwordHash) {
        @Override
        public String toString() {
            return "StoredAccount[" + view.accountId() + "]";
        }
    }

    /** A session row joined with its account. */
    record StoredSession(String sessionId, String csrfTokenHash, AccountView account, Instant lastSeenAt,
            Instant expiresAt, Instant revokedAt) {
    }

    long countAccounts();

    Optional<StoredAccount> findAccountByUsername(String username);

    Optional<StoredAccount> findAccount(AccountId accountId);

    /** @return false if the username is taken (case-insensitively) */
    boolean insertAccount(AccountView account, String passwordHash, Instant now);

    boolean disableAccount(AccountId accountId, Instant now);

    boolean updatePasswordHash(AccountId accountId, String passwordHash, Instant now);

    List<AccountView> listAccounts(PageRequest page);

    void insertSession(String sessionId, AccountId accountId, String csrfTokenHash, Instant now, Instant expiresAt);

    Optional<StoredSession> findSession(String sessionId);

    void touchSession(String sessionId, Instant now);

    boolean revokeSession(String sessionId, Instant now);

    /** Revokes every active session of the account except {@code keepSessionId} (may be null). */
    int revokeSessions(AccountId accountId, String keepSessionId, Instant now);

    void insertLoginAttempt(String usernameKey, String clientKey, boolean succeeded, Instant now);

    /** Times of failed attempts since {@code from}, oldest first. */
    List<Instant> failuresForUsername(String usernameKey, Instant from);

    List<Instant> failuresForClient(String clientKey, Instant from);

    void pruneLoginAttempts(Instant before);

    Optional<WorkspaceId> defaultWorkspace();

    /** @return false if the slug is taken */
    boolean insertWorkspace(WorkspaceId workspaceId, String slug, String name, Instant now);

    List<WorkspaceView> workspacesOf(AccountId accountId);

    Optional<WorkspaceView> workspaceOf(WorkspaceId workspaceId, AccountId accountId);

    /** The role of an active account in a workspace. */
    Optional<Role> activeRole(WorkspaceId workspaceId, AccountId accountId);

    /** @return false if the account is already a member */
    boolean insertMembership(WorkspaceId workspaceId, AccountId accountId, Role role, Instant now);

    boolean updateMembershipRole(WorkspaceId workspaceId, AccountId accountId, Role role, Instant now);

    boolean deleteMembership(WorkspaceId workspaceId, AccountId accountId);

    /** Locks the workspace's administrator memberships and counts them (for the last-administrator rule). */
    int lockAndCountAdministrators(WorkspaceId workspaceId);

    Optional<MemberView> member(WorkspaceId workspaceId, AccountId accountId);

    List<MemberView> members(WorkspaceId workspaceId, PageRequest page);

    long countMembers(WorkspaceId workspaceId);
}
