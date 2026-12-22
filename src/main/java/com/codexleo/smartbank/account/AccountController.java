package com.codexleo.smartbank.account;

import java.net.URI;
import java.time.LocalDate;
import java.util.List;

import com.codexleo.smartbank.account.dto.AccountResponse;
import com.codexleo.smartbank.account.dto.OpenAccountRequest;
import com.codexleo.smartbank.account.dto.StatementResponse;
import com.codexleo.smartbank.security.CurrentCustomer;

import jakarta.validation.Valid;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Every endpoint works on the logged-in customer's own accounts only. */
@RestController
@RequestMapping("/api/accounts")
public class AccountController {

    private final AccountService accountService;

    public AccountController(AccountService accountService) {
        this.accountService = accountService;
    }

    @PostMapping
    public ResponseEntity<AccountResponse> open(
            @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody OpenAccountRequest request) {
        AccountResponse account = accountService.open(CurrentCustomer.id(jwt), request);
        return ResponseEntity
                .created(URI.create("/api/accounts/" + account.accountNumber()))
                .body(account);
    }

    @GetMapping
    public List<AccountResponse> listMine(@AuthenticationPrincipal Jwt jwt) {
        return accountService.listMine(CurrentCustomer.id(jwt));
    }

    @GetMapping("/{accountNumber}")
    public AccountResponse getMine(
            @AuthenticationPrincipal Jwt jwt, @PathVariable String accountNumber) {
        return accountService.getMine(CurrentCustomer.id(jwt), accountNumber);
    }

    /** Defaults: the last 30 days, newest first, 20 entries per page. */
    @GetMapping("/{accountNumber}/statement")
    public StatementResponse statement(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String accountNumber,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return accountService.statement(CurrentCustomer.id(jwt), accountNumber, from, to, page, size);
    }
}
