package com.codexleo.smartbank.ledger;

import java.math.BigDecimal;
import java.time.Instant;

import com.codexleo.smartbank.account.Account;
import com.codexleo.smartbank.common.error.InvalidRequestException;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * One money movement on one account. Entries are only ever created, never changed:
 * there are no setters, and a correction would be a new, opposite entry.
 */
@Entity
@Table(name = "ledger_entries")
public class LedgerEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false, updatable = false)
    private Account account;

    // Stored as VARCHAR, not a MySQL ENUM column: adding a value later needs no ALTER TABLE.
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "entry_type", nullable = false, length = 10, updatable = false)
    private EntryType entryType;

    @Column(name = "amount", nullable = false, precision = 19, scale = 2, updatable = false)
    private BigDecimal amount;

    /** The balance right after this entry: a statement can show a running balance for free. */
    @Column(name = "balance_after", nullable = false, precision = 19, scale = 2, updatable = false)
    private BigDecimal balanceAfter;

    @Column(name = "description", nullable = false, length = 200, updatable = false)
    private String description;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected LedgerEntry() {
        // for JPA
    }

    private LedgerEntry(
            Account account,
            EntryType entryType,
            BigDecimal amount,
            BigDecimal balanceAfter,
            String description) {
        this.account = account;
        this.entryType = entryType;
        this.amount = amount;
        this.balanceAfter = balanceAfter;
        this.description = description;
        this.createdAt = Instant.now();
    }

    /** Called by {@link Account} only, at the same moment it changes its balance. */
    public static LedgerEntry record(
            Account account,
            EntryType entryType,
            BigDecimal amount,
            BigDecimal balanceAfter,
            String description) {
        if (description == null || description.isBlank()) {
            throw new InvalidRequestException("Description is required");
        }
        String trimmed = description.strip();
        if (trimmed.length() > 200) {
            throw new InvalidRequestException("Description must be at most 200 characters");
        }
        return new LedgerEntry(account, entryType, amount, balanceAfter, trimmed);
    }

    public Long getId() {
        return id;
    }

    public Account getAccount() {
        return account;
    }

    public EntryType getEntryType() {
        return entryType;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public BigDecimal getBalanceAfter() {
        return balanceAfter;
    }

    public String getDescription() {
        return description;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
