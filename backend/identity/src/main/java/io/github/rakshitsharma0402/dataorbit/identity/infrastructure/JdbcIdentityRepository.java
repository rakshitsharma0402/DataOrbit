package io.github.rakshitsharma0402.dataorbit.identity.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;

import io.github.rakshitsharma0402.dataorbit.identity.api.AccountView;
import io.github.rakshitsharma0402.dataorbit.identity.api.MemberView;
import io.github.rakshitsharma0402.dataorbit.identity.api.Role;
import io.github.rakshitsharma0402.dataorbit.identity.api.WorkspaceView;
import io.github.rakshitsharma0402.dataorbit.identity.application.IdentityRepository;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;

/** {@link IdentityRepository} on the {@code identity_} tables with plain SQL (ADR-0001). */
public final class JdbcIdentityRepository implements IdentityRepository {

    private static final String ACCOUNT_COLUMNS =
            "a.account_id, a.username, a.display_name, a.platform_admin, a.state, a.created_at, a.password_hash";

    private final JdbcClient jdbc;

    public JdbcIdentityRepository(JdbcClient jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public long countAccounts() {
        return jdbc.sql("SELECT count(*) FROM identity_accounts").query(Long.class).single();
    }

    @Override
    public Optional<StoredAccount> findAccountByUsername(String username) {
        return jdbc.sql("SELECT " + ACCOUNT_COLUMNS + " FROM identity_accounts a WHERE lower(a.username) = lower(:username)")
                .param("username", username)
                .query((rs, row) -> new StoredAccount(account(rs), rs.getString("password_hash")))
                .optional();
    }

    @Override
    public Optional<StoredAccount> findAccount(AccountId accountId) {
        return jdbc.sql("SELECT " + ACCOUNT_COLUMNS + " FROM identity_accounts a WHERE a.account_id = :id")
                .param("id", accountId.value())
                .query((rs, row) -> new StoredAccount(account(rs), rs.getString("password_hash")))
                .optional();
    }

    @Override
    public boolean insertAccount(AccountView account, String passwordHash, Instant now) {
        int inserted = jdbc.sql("""
                INSERT INTO identity_accounts (account_id, username, display_name, password_hash, platform_admin,
                                               state, created_at, updated_at)
                VALUES (:id, :username, :displayName, :hash, :admin, 'ACTIVE', :now, :now)
                ON CONFLICT DO NOTHING
                """)
                .param("id", account.accountId().value())
                .param("username", account.username())
                .param("displayName", account.displayName())
                .param("hash", passwordHash)
                .param("admin", account.platformAdmin())
                .param("now", Timestamp.from(now))
                .update();
        return inserted == 1;
    }

    @Override
    public boolean disableAccount(AccountId accountId, Instant now) {
        return jdbc.sql("UPDATE identity_accounts SET state = 'DISABLED', updated_at = :now WHERE account_id = :id AND state = 'ACTIVE'")
                .param("id", accountId.value()).param("now", Timestamp.from(now)).update() == 1;
    }

    @Override
    public boolean updatePasswordHash(AccountId accountId, String passwordHash, Instant now) {
        return jdbc.sql("UPDATE identity_accounts SET password_hash = :hash, updated_at = :now WHERE account_id = :id")
                .param("id", accountId.value()).param("hash", passwordHash).param("now", Timestamp.from(now))
                .update() == 1;
    }

    @Override
    public List<AccountView> listAccounts(PageRequest page) {
        return jdbc.sql("SELECT " + ACCOUNT_COLUMNS
                        + " FROM identity_accounts a ORDER BY lower(a.username), a.account_id LIMIT :limit OFFSET :offset")
                .param("limit", page.size()).param("offset", page.offset())
                .query((rs, row) -> account(rs))
                .list();
    }

    @Override
    public void insertSession(String sessionId, AccountId accountId, String csrfTokenHash, Instant now, Instant expiresAt) {
        jdbc.sql("""
                INSERT INTO identity_sessions (session_id, account_id, csrf_token_hash, created_at, last_seen_at, expires_at)
                VALUES (:id, :account, :csrf, :now, :now, :expires)
                """)
                .param("id", sessionId).param("account", accountId.value()).param("csrf", csrfTokenHash)
                .param("now", Timestamp.from(now)).param("expires", Timestamp.from(expiresAt))
                .update();
    }

    @Override
    public Optional<StoredSession> findSession(String sessionId) {
        return jdbc.sql("SELECT s.session_id, s.csrf_token_hash, s.last_seen_at, s.expires_at, s.revoked_at, "
                        + ACCOUNT_COLUMNS
                        + " FROM identity_sessions s JOIN identity_accounts a ON a.account_id = s.account_id"
                        + " WHERE s.session_id = :id")
                .param("id", sessionId)
                .query((rs, row) -> new StoredSession(rs.getString("session_id"), rs.getString("csrf_token_hash"),
                        account(rs), instant(rs, "last_seen_at"), instant(rs, "expires_at"), instant(rs, "revoked_at")))
                .optional();
    }

    @Override
    public void touchSession(String sessionId, Instant now) {
        jdbc.sql("UPDATE identity_sessions SET last_seen_at = :now WHERE session_id = :id AND revoked_at IS NULL AND last_seen_at < :now")
                .param("id", sessionId).param("now", Timestamp.from(now)).update();
    }

    @Override
    public boolean revokeSession(String sessionId, Instant now) {
        return jdbc.sql("UPDATE identity_sessions SET revoked_at = :now WHERE session_id = :id AND revoked_at IS NULL")
                .param("id", sessionId).param("now", Timestamp.from(now)).update() == 1;
    }

    @Override
    public int revokeSessions(AccountId accountId, String keepSessionId, Instant now) {
        return jdbc.sql("""
                UPDATE identity_sessions SET revoked_at = :now
                WHERE account_id = :account AND revoked_at IS NULL AND session_id <> :keep
                """)
                .param("account", accountId.value()).param("keep", keepSessionId == null ? "" : keepSessionId)
                .param("now", Timestamp.from(now)).update();
    }

    @Override
    public void insertLoginAttempt(String usernameKey, String clientKey, boolean succeeded, Instant now) {
        jdbc.sql("""
                INSERT INTO identity_login_attempts (attempt_id, username_key, client_key, succeeded, attempted_at)
                VALUES (:id, :username, :client, :succeeded, :now)
                """)
                .param("id", UUID.randomUUID()).param("username", usernameKey).param("client", clientKey)
                .param("succeeded", succeeded).param("now", Timestamp.from(now))
                .update();
    }

    @Override
    public List<Instant> failuresForUsername(String usernameKey, Instant from) {
        return jdbc.sql("""
                SELECT attempted_at FROM identity_login_attempts
                WHERE username_key = :key AND NOT succeeded AND attempted_at > :from ORDER BY attempted_at
                """)
                .param("key", usernameKey).param("from", Timestamp.from(from))
                .query((rs, row) -> instant(rs, "attempted_at")).list();
    }

    @Override
    public List<Instant> failuresForClient(String clientKey, Instant from) {
        return jdbc.sql("""
                SELECT attempted_at FROM identity_login_attempts
                WHERE client_key = :key AND NOT succeeded AND attempted_at > :from ORDER BY attempted_at
                """)
                .param("key", clientKey).param("from", Timestamp.from(from))
                .query((rs, row) -> instant(rs, "attempted_at")).list();
    }

    @Override
    public void pruneLoginAttempts(Instant before) {
        jdbc.sql("DELETE FROM identity_login_attempts WHERE attempted_at <= :before")
                .param("before", Timestamp.from(before)).update();
    }

    @Override
    public Optional<WorkspaceId> defaultWorkspace() {
        return jdbc.sql("SELECT workspace_id FROM identity_workspaces WHERE is_default")
                .query((rs, row) -> new WorkspaceId(rs.getObject("workspace_id", UUID.class))).optional();
    }

    @Override
    public boolean insertWorkspace(WorkspaceId workspaceId, String slug, String name, Instant now) {
        try {
            return jdbc.sql("""
                    INSERT INTO identity_workspaces (workspace_id, slug, name, is_default, created_at, updated_at)
                    VALUES (:id, :slug, :name, FALSE, :now, :now)
                    """)
                    .param("id", workspaceId.value()).param("slug", slug).param("name", name)
                    .param("now", Timestamp.from(now)).update() == 1;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    @Override
    public List<WorkspaceView> workspacesOf(AccountId accountId) {
        return jdbc.sql("""
                SELECT w.workspace_id, w.slug, w.name, w.is_default, m.role
                FROM identity_workspaces w JOIN identity_memberships m ON m.workspace_id = w.workspace_id
                WHERE m.account_id = :account
                ORDER BY lower(w.name), w.workspace_id
                """)
                .param("account", accountId.value())
                .query((rs, row) -> workspace(rs)).list();
    }

    @Override
    public Optional<WorkspaceView> workspaceOf(WorkspaceId workspaceId, AccountId accountId) {
        return jdbc.sql("""
                SELECT w.workspace_id, w.slug, w.name, w.is_default, m.role
                FROM identity_workspaces w JOIN identity_memberships m ON m.workspace_id = w.workspace_id
                WHERE w.workspace_id = :workspace AND m.account_id = :account
                """)
                .param("workspace", workspaceId.value()).param("account", accountId.value())
                .query((rs, row) -> workspace(rs)).optional();
    }

    @Override
    public Optional<Role> activeRole(WorkspaceId workspaceId, AccountId accountId) {
        return jdbc.sql("""
                SELECT m.role FROM identity_memberships m JOIN identity_accounts a ON a.account_id = m.account_id
                WHERE m.workspace_id = :workspace AND m.account_id = :account AND a.state = 'ACTIVE'
                """)
                .param("workspace", workspaceId.value()).param("account", accountId.value())
                .query((rs, row) -> Role.valueOf(rs.getString("role"))).optional();
    }

    @Override
    public boolean insertMembership(WorkspaceId workspaceId, AccountId accountId, Role role, Instant now) {
        return jdbc.sql("""
                INSERT INTO identity_memberships (workspace_id, account_id, role, created_at, updated_at)
                VALUES (:workspace, :account, :role, :now, :now)
                ON CONFLICT DO NOTHING
                """)
                .param("workspace", workspaceId.value()).param("account", accountId.value())
                .param("role", role.name()).param("now", Timestamp.from(now)).update() == 1;
    }

    @Override
    public boolean updateMembershipRole(WorkspaceId workspaceId, AccountId accountId, Role role, Instant now) {
        return jdbc.sql("""
                UPDATE identity_memberships SET role = :role, updated_at = :now
                WHERE workspace_id = :workspace AND account_id = :account
                """)
                .param("workspace", workspaceId.value()).param("account", accountId.value())
                .param("role", role.name()).param("now", Timestamp.from(now)).update() == 1;
    }

    @Override
    public boolean deleteMembership(WorkspaceId workspaceId, AccountId accountId) {
        return jdbc.sql("DELETE FROM identity_memberships WHERE workspace_id = :workspace AND account_id = :account")
                .param("workspace", workspaceId.value()).param("account", accountId.value()).update() == 1;
    }

    @Override
    public int lockAndCountAdministrators(WorkspaceId workspaceId) {
        // Locks the workspace row first, so concurrent demotions of two administrators serialize.
        jdbc.sql("SELECT workspace_id FROM identity_workspaces WHERE workspace_id = :workspace FOR UPDATE")
                .param("workspace", workspaceId.value()).query(UUID.class).optional();
        return jdbc.sql("""
                SELECT count(*) FROM identity_memberships m JOIN identity_accounts a ON a.account_id = m.account_id
                WHERE m.workspace_id = :workspace AND m.role = 'ADMINISTRATOR' AND a.state = 'ACTIVE'
                """)
                .param("workspace", workspaceId.value()).query(Integer.class).single();
    }

    @Override
    public Optional<MemberView> member(WorkspaceId workspaceId, AccountId accountId) {
        return jdbc.sql("""
                SELECT a.account_id, a.username, a.display_name, a.state, m.role
                FROM identity_memberships m JOIN identity_accounts a ON a.account_id = m.account_id
                WHERE m.workspace_id = :workspace AND m.account_id = :account
                """)
                .param("workspace", workspaceId.value()).param("account", accountId.value())
                .query((rs, row) -> member(rs)).optional();
    }

    @Override
    public List<MemberView> members(WorkspaceId workspaceId, PageRequest page) {
        return jdbc.sql("""
                SELECT a.account_id, a.username, a.display_name, a.state, m.role
                FROM identity_memberships m JOIN identity_accounts a ON a.account_id = m.account_id
                WHERE m.workspace_id = :workspace
                ORDER BY lower(a.username), a.account_id
                LIMIT :limit OFFSET :offset
                """)
                .param("workspace", workspaceId.value()).param("limit", page.size()).param("offset", page.offset())
                .query((rs, row) -> member(rs)).list();
    }

    @Override
    public long countMembers(WorkspaceId workspaceId) {
        return jdbc.sql("SELECT count(*) FROM identity_memberships WHERE workspace_id = :workspace")
                .param("workspace", workspaceId.value()).query(Long.class).single();
    }

    private static AccountView account(ResultSet rs) throws SQLException {
        return new AccountView(new AccountId(rs.getObject("account_id", UUID.class)), rs.getString("username"),
                rs.getString("display_name"), rs.getBoolean("platform_admin"), "ACTIVE".equals(rs.getString("state")),
                instant(rs, "created_at"));
    }

    private static WorkspaceView workspace(ResultSet rs) throws SQLException {
        return new WorkspaceView(new WorkspaceId(rs.getObject("workspace_id", UUID.class)), rs.getString("slug"),
                rs.getString("name"), rs.getBoolean("is_default"), Role.valueOf(rs.getString("role")));
    }

    private static MemberView member(ResultSet rs) throws SQLException {
        return new MemberView(new AccountId(rs.getObject("account_id", UUID.class)), rs.getString("username"),
                rs.getString("display_name"), Role.valueOf(rs.getString("role")), "ACTIVE".equals(rs.getString("state")));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
