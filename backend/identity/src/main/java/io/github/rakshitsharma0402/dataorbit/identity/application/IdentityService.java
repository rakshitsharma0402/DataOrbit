package io.github.rakshitsharma0402.dataorbit.identity.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionOperations;

import io.github.rakshitsharma0402.dataorbit.identity.api.AccountCommands;
import io.github.rakshitsharma0402.dataorbit.identity.api.AccountQueries;
import io.github.rakshitsharma0402.dataorbit.identity.api.AccountView;
import io.github.rakshitsharma0402.dataorbit.identity.api.AuthenticatedSession;
import io.github.rakshitsharma0402.dataorbit.identity.api.AuthenticationService;
import io.github.rakshitsharma0402.dataorbit.identity.api.IdentityErrors;
import io.github.rakshitsharma0402.dataorbit.identity.api.IdentityException;
import io.github.rakshitsharma0402.dataorbit.identity.api.IdentitySettings;
import io.github.rakshitsharma0402.dataorbit.identity.api.LoginRateLimitedException;
import io.github.rakshitsharma0402.dataorbit.identity.api.MemberView;
import io.github.rakshitsharma0402.dataorbit.identity.api.MembershipCommands;
import io.github.rakshitsharma0402.dataorbit.identity.api.MembershipQueries;
import io.github.rakshitsharma0402.dataorbit.identity.api.NewSession;
import io.github.rakshitsharma0402.dataorbit.identity.api.Role;
import io.github.rakshitsharma0402.dataorbit.identity.api.SessionLookup;
import io.github.rakshitsharma0402.dataorbit.identity.api.WorkspaceCommands;
import io.github.rakshitsharma0402.dataorbit.identity.api.WorkspaceQueries;
import io.github.rakshitsharma0402.dataorbit.identity.api.WorkspaceView;
import io.github.rakshitsharma0402.dataorbit.identity.application.IdentityRepository.StoredAccount;
import io.github.rakshitsharma0402.dataorbit.identity.application.IdentityRepository.StoredSession;
import io.github.rakshitsharma0402.dataorbit.identity.domain.IdentityRules;
import io.github.rakshitsharma0402.dataorbit.identity.domain.PasswordHasher;
import io.github.rakshitsharma0402.dataorbit.identity.domain.RolePermissions;
import io.github.rakshitsharma0402.dataorbit.identity.domain.SessionTokens;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessControl;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccessDeniedException;
import io.github.rakshitsharma0402.dataorbit.kernel.api.AccountId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.CorrelationId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEvent;
import io.github.rakshitsharma0402.dataorbit.kernel.api.DomainEventPublisher;
import io.github.rakshitsharma0402.dataorbit.kernel.api.KernelErrors;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Page;
import io.github.rakshitsharma0402.dataorbit.kernel.api.PageRequest;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Permission;
import io.github.rakshitsharma0402.dataorbit.kernel.api.Principal;
import io.github.rakshitsharma0402.dataorbit.kernel.api.ResourceRef;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceContext;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceId;
import io.github.rakshitsharma0402.dataorbit.kernel.api.WorkspaceNotFoundException;

/**
 * The identity domain's application service: sign-in and sessions, accounts, workspaces, memberships
 * and the {@link AccessControl} implementation. Every change and its events commit in one short
 * transaction; password hashing runs outside any transaction.
 */
public final class IdentityService implements AuthenticationService, AccountCommands, AccountQueries,
        WorkspaceCommands, WorkspaceQueries, MembershipCommands, MembershipQueries, AccessControl {

    private static final Logger LOG = LoggerFactory.getLogger(IdentityService.class);
    private static final Duration TOUCH_INTERVAL = Duration.ofMinutes(1);

    private final IdentityRepository repository;
    private final DomainEventPublisher events;
    private final PasswordHasher hasher;
    private final SessionTokens tokens;
    private final IdentitySettings settings;
    private final TransactionOperations transactions;
    private final Clock clock;

    public IdentityService(IdentityRepository repository, DomainEventPublisher events, PasswordHasher hasher,
            SessionTokens tokens, IdentitySettings settings, TransactionOperations transactions, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.events = Objects.requireNonNull(events, "events");
        this.hasher = Objects.requireNonNull(hasher, "hasher");
        this.tokens = Objects.requireNonNull(tokens, "tokens");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    // --- Authentication ------------------------------------------------------------------------

    @Override
    public NewSession login(String username, String password, String clientAddress, CorrelationId correlationId) {
        String usernameKey = IdentityRules.usernameKey(username == null ? "" : username.strip());
        String clientKey = SessionTokens.sha256Hex(clientAddress == null ? "" : clientAddress);
        Instant started = clock.instant();
        transactions.executeWithoutResult(status -> requireNotRateLimited(usernameKey, clientKey, started));

        // Hashing is slow on purpose; it runs outside any transaction. An unknown name costs the same.
        Optional<StoredAccount> account = usernameKey.isEmpty() ? Optional.empty()
                : repository.findAccountByUsername(usernameKey);
        String candidate = password == null ? "" : password;
        boolean matches;
        if (account.isPresent()) {
            matches = hasher.matches(candidate, account.get().passwordHash());
        } else {
            hasher.matchNothing(candidate);
            matches = false;
        }
        boolean succeeded = matches && account.get().view().active();
        String rehash = succeeded && hasher.needsRehash(account.get().passwordHash()) ? hasher.hash(candidate) : null;

        Instant now = clock.instant();
        NewSession session = transactions.execute(status -> {
            repository.insertLoginAttempt(usernameKey, clientKey, succeeded, now);
            if (!succeeded) {
                events.publish(DomainEvent.of("identity.login.failed", now, null, Principal.SYSTEM, correlationId,
                        account.map(a -> ResourceRef.of("ACCOUNT", a.view().accountId())).orElse(null),
                        Map.of("knownAccount", account.isPresent())));
                return null;
            }
            AccountView view = account.get().view();
            if (rehash != null) {
                repository.updatePasswordHash(view.accountId(), rehash, now);
            }
            String token = tokens.newToken();
            String csrf = SessionTokens.csrfToken(token);
            Instant expiresAt = now.plus(settings.sessionAbsoluteTimeout());
            repository.insertSession(SessionTokens.sha256Hex(token), view.accountId(), SessionTokens.sha256Hex(csrf),
                    now, expiresAt);
            events.publish(DomainEvent.of("identity.login.succeeded", now, null, Principal.account(view.accountId()),
                    correlationId, ResourceRef.of("ACCOUNT", view.accountId()), Map.of()));
            return new NewSession(token, new AuthenticatedSession(view, csrf, expiresAt));
        });
        if (session == null) {
            throw new IdentityException(IdentityErrors.INVALID_CREDENTIALS, "The username or password is wrong.");
        }
        return session;
    }

    private void requireNotRateLimited(String usernameKey, String clientKey, Instant now) {
        Duration window = settings.loginWindow();
        Instant from = now.minus(window);
        repository.pruneLoginAttempts(from);
        Optional<Duration> wait = waitFor(repository.failuresForUsername(usernameKey, from),
                settings.loginMaxFailuresPerUsername(), window, now)
                .or(() -> waitFor(repository.failuresForClient(clientKey, from),
                        settings.loginMaxFailuresPerClient(), window, now));
        if (wait.isPresent()) {
            throw new LoginRateLimitedException(wait.get());
        }
    }

    /** How long until fewer than {@code max} failures remain in the window, if that many are in it now. */
    static Optional<Duration> waitFor(List<Instant> failuresOldestFirst, int max, Duration window, Instant now) {
        if (failuresOldestFirst.size() < max) {
            return Optional.empty();
        }
        Instant freedAt = failuresOldestFirst.get(failuresOldestFirst.size() - max).plus(window);
        long seconds = Math.max(1, (Duration.between(now, freedAt).toMillis() + 999) / 1000);
        return Optional.of(Duration.ofSeconds(seconds));
    }

    @Override
    public SessionResult authenticate(String token) {
        return lookup(token, true);
    }

    @Override
    public SessionResult check(String token) {
        return lookup(token, false);
    }

    private SessionResult lookup(String token, boolean recordActivity) {
        if (!SessionTokens.wellFormed(token)) {
            return new SessionResult.Invalid(SessionLookup.UNKNOWN);
        }
        String sessionId = SessionTokens.sha256Hex(token);
        Optional<StoredSession> found = repository.findSession(sessionId);
        if (found.isEmpty()) {
            return new SessionResult.Invalid(SessionLookup.UNKNOWN);
        }
        StoredSession session = found.get();
        Instant now = clock.instant();
        boolean valid = session.revokedAt() == null
                && now.isBefore(session.expiresAt())
                && now.isBefore(session.lastSeenAt().plus(settings.sessionIdleTimeout()))
                && session.account().active();
        if (!valid) {
            return new SessionResult.Invalid(SessionLookup.EXPIRED);
        }
        if (recordActivity && !now.isBefore(session.lastSeenAt().plus(TOUCH_INTERVAL))) {
            transactions.executeWithoutResult(status -> repository.touchSession(sessionId, now));
        }
        return new SessionResult.Valid(
                new AuthenticatedSession(session.account(), SessionTokens.csrfToken(token), session.expiresAt()));
    }

    @Override
    public boolean csrfTokenMatches(String sessionToken, String csrfToken) {
        if (!SessionTokens.wellFormed(sessionToken) || csrfToken == null || csrfToken.length() > 128) {
            return false;
        }
        return repository.findSession(SessionTokens.sha256Hex(sessionToken))
                .map(session -> SessionTokens.digestsEqual(session.csrfTokenHash(), SessionTokens.sha256Hex(csrfToken)))
                .orElse(false);
    }

    @Override
    public void logout(String token, CorrelationId correlationId) {
        if (!SessionTokens.wellFormed(token)) {
            return;
        }
        String sessionId = SessionTokens.sha256Hex(token);
        transactions.executeWithoutResult(status -> repository.findSession(sessionId).ifPresent(session -> {
            Instant now = clock.instant();
            if (repository.revokeSession(sessionId, now)) {
                AccountId accountId = session.account().accountId();
                events.publish(DomainEvent.of("identity.session.ended", now, null, Principal.account(accountId),
                        correlationId, ResourceRef.of("ACCOUNT", accountId), Map.of("reason", "LOGOUT")));
            }
        }));
    }

    // --- Accounts ------------------------------------------------------------------------------

    @Override
    public AccountView create(AccountId actor, NewAccount account, CorrelationId correlationId) {
        requirePlatformAdmin(actor);
        return createAccount(Principal.account(actor), account, correlationId);
    }

    private AccountView createAccount(Principal actor, NewAccount account, CorrelationId correlationId) {
        IdentityRules.checkNewAccount(account.username(), account.displayName(), account.password());
        String hash = hasher.hash(account.password());
        Instant now = clock.instant();
        AccountView view = new AccountView(AccountId.random(), account.username(), account.displayName().strip(),
                account.platformAdmin(), true, now);
        transactions.executeWithoutResult(status -> {
            if (!repository.insertAccount(view, hash, now)) {
                throw new IdentityException(IdentityErrors.USERNAME_TAKEN, "An account with this username exists.");
            }
            events.publish(DomainEvent.of("identity.account.created", now, null, actor, correlationId,
                    ResourceRef.of("ACCOUNT", view.accountId()), Map.of("platformAdmin", view.platformAdmin())));
        });
        return view;
    }

    @Override
    public AccountView disable(AccountId actor, AccountId accountId, CorrelationId correlationId) {
        requirePlatformAdmin(actor);
        return transactions.execute(status -> {
            StoredAccount account = repository.findAccount(accountId).orElseThrow(() -> accountNotFound(accountId));
            Instant now = clock.instant();
            if (repository.disableAccount(accountId, now)) {
                repository.revokeSessions(accountId, null, now);
                events.publish(DomainEvent.of("identity.account.disabled", now, null, Principal.account(actor),
                        correlationId, ResourceRef.of("ACCOUNT", accountId), Map.of()));
                events.publish(DomainEvent.of("identity.session.ended", now, null, Principal.account(actor),
                        correlationId, ResourceRef.of("ACCOUNT", accountId), Map.of("reason", "ACCOUNT_DISABLED")));
            }
            AccountView view = account.view();
            return new AccountView(view.accountId(), view.username(), view.displayName(), view.platformAdmin(), false,
                    view.createdAt());
        });
    }

    @Override
    public void changePassword(AccountId actor, String currentPassword, String newPassword, CorrelationId correlationId) {
        StoredAccount account = repository.findAccount(actor).orElseThrow(() -> accountNotFound(actor));
        if (!hasher.matches(currentPassword == null ? "" : currentPassword, account.passwordHash())) {
            throw new IdentityException(IdentityErrors.INVALID_CREDENTIALS, "The current password is wrong.");
        }
        IdentityRules.checkNewPassword("newPassword", newPassword);
        String hash = hasher.hash(newPassword);
        transactions.executeWithoutResult(status -> {
            Instant now = clock.instant();
            repository.updatePasswordHash(actor, hash, now);
            repository.revokeSessions(actor, null, now);
            events.publish(DomainEvent.of("identity.account.password-changed", now, null, Principal.account(actor),
                    correlationId, ResourceRef.of("ACCOUNT", actor), Map.of()));
            events.publish(DomainEvent.of("identity.session.ended", now, null, Principal.account(actor),
                    correlationId, ResourceRef.of("ACCOUNT", actor), Map.of("reason", "PASSWORD_CHANGED")));
        });
    }

    @Override
    public Page<AccountView> list(AccountId actor, PageRequest page) {
        requirePlatformAdmin(actor);
        return Page.of(repository.listAccounts(page), page, repository.countAccounts());
    }

    /**
     * Creates the first platform administrator and makes it administrator of the default workspace,
     * if no account exists yet. Does nothing once any account exists.
     *
     * @return whether the account was created
     */
    public boolean setUpFirstAdministrator(String username, String password, CorrelationId correlationId) {
        if (repository.countAccounts() > 0) {
            return false;
        }
        AccountView admin = createAccount(Principal.SYSTEM, new NewAccount(username, username, password, true),
                correlationId);
        transactions.executeWithoutResult(status -> {
            WorkspaceId workspace = repository.defaultWorkspace()
                    .orElseThrow(() -> new IllegalStateException("The default workspace is missing"));
            addMembership(Principal.SYSTEM, workspace, admin.accountId(), Role.ADMINISTRATOR, correlationId);
        });
        LOG.info("Created the first platform administrator; it administers the default workspace");
        return true;
    }

    // --- Workspaces and memberships ------------------------------------------------------------

    @Override
    public WorkspaceView create(AccountId actor, String slug, String name, CorrelationId correlationId) {
        requirePlatformAdmin(actor);
        IdentityRules.checkWorkspace(slug, name);
        WorkspaceId workspaceId = WorkspaceId.random();
        return transactions.execute(status -> {
            Instant now = clock.instant();
            if (!repository.insertWorkspace(workspaceId, slug, name.strip(), now)) {
                throw new IdentityException(IdentityErrors.WORKSPACE_SLUG_TAKEN, "A workspace with this slug exists.");
            }
            events.publish(DomainEvent.of("identity.workspace.created", now, workspaceId, Principal.account(actor),
                    correlationId, ResourceRef.of("WORKSPACE", workspaceId), Map.of("slug", slug)));
            addMembership(Principal.account(actor), workspaceId, actor, Role.ADMINISTRATOR, correlationId);
            return new WorkspaceView(workspaceId, slug, name.strip(), false, Role.ADMINISTRATOR);
        });
    }

    @Override
    public List<WorkspaceView> listForAccount(AccountId accountId) {
        return repository.workspacesOf(accountId);
    }

    @Override
    public WorkspaceView find(WorkspaceContext context) {
        require(context, Permission.WORKSPACE_READ);
        AccountId account = accountOf(context);
        return repository.workspaceOf(context.workspaceId(), account)
                .orElseThrow(() -> new WorkspaceNotFoundException(context.workspaceId()));
    }

    @Override
    public MemberView add(WorkspaceContext context, AccountId accountId, Role role) {
        require(context, Permission.MEMBERS_MANAGE);
        return transactions.execute(status -> {
            StoredAccount account = repository.findAccount(accountId).orElseThrow(() -> accountNotFound(accountId));
            if (!account.view().active()) {
                throw accountNotFound(accountId);
            }
            addMembership(context.principal(), context.workspaceId(), accountId, role, context.correlationId());
            return repository.member(context.workspaceId(), accountId).orElseThrow();
        });
    }

    private void addMembership(Principal actor, WorkspaceId workspaceId, AccountId accountId, Role role,
            CorrelationId correlationId) {
        Instant now = clock.instant();
        if (!repository.insertMembership(workspaceId, accountId, role, now)) {
            throw new IdentityException(IdentityErrors.MEMBERSHIP_EXISTS, "The account is already a member.");
        }
        events.publish(DomainEvent.of("identity.membership.added", now, workspaceId, actor, correlationId,
                ResourceRef.of("ACCOUNT", accountId), Map.of("role", role.name())));
    }

    @Override
    public MemberView changeRole(WorkspaceContext context, AccountId accountId, Role role) {
        require(context, Permission.MEMBERS_MANAGE);
        return transactions.execute(status -> {
            MemberView current = repository.member(context.workspaceId(), accountId)
                    .orElseThrow(() -> membershipNotFound(accountId));
            if (current.role() == role) {
                return current;
            }
            if (current.role() == Role.ADMINISTRATOR) {
                requireAnotherAdministrator(context.workspaceId());
            }
            Instant now = clock.instant();
            repository.updateMembershipRole(context.workspaceId(), accountId, role, now);
            events.publish(DomainEvent.of("identity.membership.role-changed", now, context.workspaceId(),
                    context.principal(), context.correlationId(), ResourceRef.of("ACCOUNT", accountId),
                    Map.of("from", current.role().name(), "to", role.name())));
            return repository.member(context.workspaceId(), accountId).orElseThrow();
        });
    }

    @Override
    public void remove(WorkspaceContext context, AccountId accountId) {
        require(context, Permission.MEMBERS_MANAGE);
        transactions.executeWithoutResult(status -> {
            MemberView current = repository.member(context.workspaceId(), accountId)
                    .orElseThrow(() -> membershipNotFound(accountId));
            if (current.role() == Role.ADMINISTRATOR) {
                requireAnotherAdministrator(context.workspaceId());
            }
            repository.deleteMembership(context.workspaceId(), accountId);
            events.publish(DomainEvent.of("identity.membership.removed", clock.instant(), context.workspaceId(),
                    context.principal(), context.correlationId(), ResourceRef.of("ACCOUNT", accountId),
                    Map.of("role", current.role().name())));
        });
    }

    private void requireAnotherAdministrator(WorkspaceId workspaceId) {
        if (repository.lockAndCountAdministrators(workspaceId) <= 1) {
            throw new IdentityException(IdentityErrors.LAST_ADMINISTRATOR,
                    "A workspace keeps at least one administrator.");
        }
    }

    @Override
    public Page<MemberView> members(WorkspaceContext context, PageRequest page) {
        require(context, Permission.WORKSPACE_READ);
        return Page.of(repository.members(context.workspaceId(), page), page,
                repository.countMembers(context.workspaceId()));
    }

    // --- Access control ------------------------------------------------------------------------

    @Override
    public void require(WorkspaceContext context, Permission permission) {
        if (context.principal() instanceof Principal.SystemPrincipal) {
            return;
        }
        Role role = repository.activeRole(context.workspaceId(), accountOf(context))
                .orElseThrow(() -> new WorkspaceNotFoundException(context.workspaceId()));
        if (!RolePermissions.holds(role, permission)) {
            throw new AccessDeniedException(permission);
        }
    }

    @Override
    public boolean allows(WorkspaceContext context, Permission permission) {
        if (context.principal() instanceof Principal.SystemPrincipal) {
            return true;
        }
        return repository.activeRole(context.workspaceId(), accountOf(context))
                .map(role -> RolePermissions.holds(role, permission))
                .orElse(false);
    }

    private static AccountId accountOf(WorkspaceContext context) {
        return switch (context.principal()) {
            case Principal.AccountPrincipal account -> account.accountId();
            case Principal.SystemPrincipal system -> throw new IllegalArgumentException("Not an account");
        };
    }

    @Override
    public boolean isActivePlatformAdministrator(AccountId accountId) {
        return repository.findAccount(accountId)
                .map(account -> account.view().active() && account.view().platformAdmin())
                .orElse(false);
    }

    private void requirePlatformAdmin(AccountId actor) {
        if (!isActivePlatformAdministrator(actor)) {
            throw new IdentityException(KernelErrors.FORBIDDEN, "This action needs a platform administrator.");
        }
    }

    private static IdentityException accountNotFound(AccountId accountId) {
        return new IdentityException(IdentityErrors.ACCOUNT_NOT_FOUND, "The account does not exist.",
                ResourceRef.of("ACCOUNT", accountId));
    }

    private static IdentityException membershipNotFound(AccountId accountId) {
        return new IdentityException(IdentityErrors.MEMBERSHIP_NOT_FOUND, "The account is not a member.",
                ResourceRef.of("ACCOUNT", accountId));
    }
}
