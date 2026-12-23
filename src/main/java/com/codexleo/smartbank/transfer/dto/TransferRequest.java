package com.codexleo.smartbank.transfer.dto;

import java.math.BigDecimal;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record TransferRequest(
        @NotBlank(message = "Source account is required")
        @Pattern(regexp = "\\d{12}", message = "Account numbers have 12 digits")
        String fromAccountNumber,

        @NotBlank(message = "Destination account is required")
        @Pattern(regexp = "\\d{12}", message = "Account numbers have 12 digits")
        String toAccountNumber,

        @NotNull(message = "Amount is required")
        @Positive(message = "Amount must be greater than zero")
        @Digits(integer = 17, fraction = 2, message = "Amount can have at most 2 decimal places")
        BigDecimal amount,

        @Size(max = 100, message = "Note must be at most 100 characters")
        String note
) {
}
