package com.codexleo.smartbank.account.dto;

import java.math.BigDecimal;
import java.time.Instant;

import com.codexleo.smartbank.account.Account;
import com.codexleo.smartbank.account.AccountStatus;
import com.codexleo.smartbank.account.AccountType;

/** The internal database ID is not exposed; customers know their account by its number. */
public record AccountResponse(
        String accountNumber,
        AccountType type,
        AccountStatus status,
        BigDecimal balance,
        String currency,
        Instant openedAt
) {

    public static AccountResponse from(Account account) {
        return new AccountResponse(
                account.getAccountNumber(),
                account.getType(),
                account.getStatus(),
                account.getBalance(),
                account.getCurrency(),
                account.getCreatedAt());
    }
}
