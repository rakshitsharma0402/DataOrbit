package io.github.rakshitsharma0402.dataorbit.web.application;

import java.net.URI;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.github.rakshitsharma0402.dataorbit.identity.api.AccountCommands;
import io.github.rakshitsharma0402.dataorbit.identity.api.AccountQueries;
import io.github.rakshitsharma0402.dataorbit.identity.api.AccountView;
import io.github.rakshitsharma0402.dataorbit.web.application.ApiDtos.Account;
import io.github.rakshitsharma0402.dataorbit.web.application.ApiDtos.CreateAccountRequest;
import io.github.rakshitsharma0402.dataorbit.web.application.ApiDtos.PageBody;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.ApiContract;
import io.github.rakshitsharma0402.dataorbit.web.infrastructure.CurrentSession;

/** {@code /api/v2/accounts}: account management for platform administrators. */
@RestController
@RequestMapping("/api/v2/accounts")
public class AccountController {

    private final AccountCommands commands;
    private final AccountQueries queries;

    public AccountController(AccountCommands commands, AccountQueries queries) {
        this.commands = commands;
        this.queries = queries;
    }

    /** All accounts. Platform administrators only. Errors: 400, 401, 403 FORBIDDEN. */
    @ApiContract(permission = "platform.admin", errors = {"INVALID_REQUEST", "FORBIDDEN"})
    @GetMapping
    public PageBody<Account> list(@RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size, HttpServletRequest request) {
        return PageBody.of(queries.list(CurrentSession.account(request), Paging.of(page, size)).map(Account::of));
    }

    /** Creates an account. Platform administrators only. Errors: 400, 401, 403, 409 USERNAME_TAKEN. */
    @ApiContract(permission = "platform.admin", success = 201, errors = {"INVALID_REQUEST", "FORBIDDEN", "USERNAME_TAKEN"})
    @PostMapping
    public ResponseEntity<Account> create(@RequestBody CreateAccountRequest create, HttpServletRequest request) {
        AccountView created = commands.create(CurrentSession.account(request),
                new AccountCommands.NewAccount(create.username(), create.displayName(), create.password(),
                        Boolean.TRUE.equals(create.platformAdmin())),
                CurrentSession.correlationId(request));
        return ResponseEntity.created(URI.create("/api/v2/accounts/" + created.accountId())).body(Account.of(created));
    }

    /** Disables an account and ends its sessions. Errors: 401, 403, 404 ACCOUNT_NOT_FOUND. */
    @ApiContract(permission = "platform.admin", errors = {"INVALID_REQUEST", "FORBIDDEN", "ACCOUNT_NOT_FOUND"})
    @PostMapping("/{accountId}/disable")
    public Account disable(@PathVariable String accountId, HttpServletRequest request) {
        return Account.of(commands.disable(CurrentSession.account(request), Ids.accountInPath(accountId),
                CurrentSession.correlationId(request)));
    }
}
