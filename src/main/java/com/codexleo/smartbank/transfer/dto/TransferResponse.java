package com.codexleo.smartbank.transfer.dto;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * What the sender sees. It includes the sender's balance after the transfer, but never
 * the receiver's balance: that belongs to someone else.
 */
public record TransferResponse(
        String reference,
        String fromAccountNumber,
        String toAccountNumber,
        BigDecimal amount,
        String note,
        BigDecimal fromBalanceAfter,
        Instant createdAt
) {
}
