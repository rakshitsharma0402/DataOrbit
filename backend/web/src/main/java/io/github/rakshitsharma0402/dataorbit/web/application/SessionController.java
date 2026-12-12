package io.github.rakshitsharma0402.dataorbit.web.application;

import java.time.Duration;
import java.time.Instant;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.github.rakshitsharma0402.dataorbit.identity.api.AccountCommands;
import io.github.rakshitsharma0402.dataorbit.identity.api.AuthenticatedSession;
import io.github.rakshitsharma0402.dataorbit.identity.api.AuthenticationService;
import io.github.rakshitsharma0402.dataorbit.identity.api.NewSession;
import io.github.rakshitsharma0402.dataorbit.identity.api.WorkspaceQueries;
import io.github.rakshitsharma0402.dataorbit.web.application.ApiDtos.Account;
import io.github.rakshitsharma0402.dataorbit.web.application.ApiDtos.LoginRequest;
import io.github.rakshitsharma0402.dataorbit.web.application.ApiDtos.PasswordChangeRequest;
import io.github.rakshitsharma0402.dataorbit.web.application.ApiDtos.Session;
import io.github.rakshitsharma0402.dataorbit.web.application.ApiDtos.Workspace;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.ApiContract;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.CurrentSession;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.SessionCookie;

/**
 * {@code /api/v2/session}: sign in ({@code POST}), the current session ({@code GET}) and sign out
 * ({@code DELETE}) (specification 05, section 2.1).
 */
@RestController
@RequestMapping("/api/v2/session")
public class SessionController {

    private final AuthenticationService authentication;
    private final WorkspaceQueries workspaces;
    private final AccountCommands accounts;

    public SessionController(AuthenticationService authentication, WorkspaceQueries workspaces, AccountCommands accounts) {
        this.authentication = authentication;
        this.workspaces = workspaces;
        this.accounts = accounts;
    }

    /** Signs in; sets the session cookie. Errors: 400, 401 INVALID_CREDENTIALS, 429 LOGIN_RATE_LIMITED. Public. */
    @ApiContract(authenticated = false, errors = {"INVALID_REQUEST", "INVALID_CREDENTIALS", "LOGIN_RATE_LIMITED"})
    @PostMapping
    public ResponseEntity<Session> login(@RequestBody LoginRequest login, HttpServletRequest request) {
        NewSession created = authentication.login(login.username(), login.password(), request.getRemoteAddr(),
                CurrentSession.correlationId(request));
        Duration maxAge = Duration.between(Instant.now(), created.session().expiresAt());
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, SessionCookie.issue(request, created.token(), maxAge))
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(body(created.session()));
    }

    /** The signed-in account, its workspaces and the CSRF token. Errors: 401. */
    @ApiContract
    @GetMapping
    public ResponseEntity<Session> current(HttpServletRequest request) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(body(CurrentSession.require(request)));
    }

    /** Signs out: revokes the session and clears the cookie. Errors: 403 CSRF_TOKEN_INVALID. Public. */
    @ApiContract(authenticated = false, success = 204, errors = "CSRF_TOKEN_INVALID")
    @DeleteMapping
    public ResponseEntity<Void> logout(HttpServletRequest request) {
        SessionCookie.token(request).ifPresent(token -> authentication.logout(token, CurrentSession.correlationId(request)));
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, SessionCookie.clear(request)).build();
    }

    /** Changes the signed-in account's password and ends all its sessions. Errors: 400, 401, 403. */
    @ApiContract(success = 204, errors = {"INVALID_REQUEST", "INVALID_CREDENTIALS"})
    @PostMapping("/password")
    public ResponseEntity<Void> changePassword(@RequestBody PasswordChangeRequest change, HttpServletRequest request) {
        accounts.changePassword(CurrentSession.account(request), change.currentPassword(), change.newPassword(),
                CurrentSession.correlationId(request));
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, SessionCookie.clear(request)).build();
    }

    private Session body(AuthenticatedSession session) {
        return new Session(Account.of(session.account()),
                workspaces.listForAccount(session.account().accountId()).stream().map(Workspace::of).toList(),
                session.csrfToken(), session.expiresAt());
    }
}
