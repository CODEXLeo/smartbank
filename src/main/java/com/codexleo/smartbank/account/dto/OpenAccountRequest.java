package com.codexleo.smartbank.account.dto;

import java.math.BigDecimal;

import com.codexleo.smartbank.account.AccountType;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

public record OpenAccountRequest(
        @NotNull(message = "Account type is required (SAVINGS or CURRENT)")
        AccountType type,

        // Optional. Absent or 0 opens an empty account.
        @PositiveOrZero(message = "Initial deposit cannot be negative")
        @Digits(integer = 17, fraction = 2, message = "Initial deposit can have at most 2 decimal places")
        BigDecimal initialDeposit
) {
}
