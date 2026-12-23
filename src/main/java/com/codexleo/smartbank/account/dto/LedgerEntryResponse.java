package com.codexleo.smartbank.account.dto;

import java.math.BigDecimal;
import java.time.Instant;

import com.codexleo.smartbank.ledger.EntryType;
import com.codexleo.smartbank.ledger.LedgerEntry;

public record LedgerEntryResponse(
        Long id,
        EntryType type,
        BigDecimal amount,
        BigDecimal balanceAfter,
        String description,
        String transferReference,
        Instant createdAt
) {

    public static LedgerEntryResponse from(LedgerEntry entry) {
        return new LedgerEntryResponse(
                entry.getId(),
                entry.getEntryType(),
                entry.getAmount(),
                entry.getBalanceAfter(),
                entry.getDescription(),
                entry.getTransfer() == null ? null : entry.getTransfer().getReference(),
                entry.getCreatedAt());
    }
}
