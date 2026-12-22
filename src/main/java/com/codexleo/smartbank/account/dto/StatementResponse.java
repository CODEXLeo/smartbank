package com.codexleo.smartbank.account.dto;

import java.time.LocalDate;
import java.util.List;

/**
 * One page of an account statement. Our own record instead of Spring's Page object,
 * so the JSON shape is decided here and stays stable across framework upgrades.
 */
public record StatementResponse(
        String accountNumber,
        LocalDate from,
        LocalDate to,
        int page,
        int size,
        long totalEntries,
        int totalPages,
        List<LedgerEntryResponse> entries
) {
}
