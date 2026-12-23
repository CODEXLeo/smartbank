package com.codexleo.smartbank.account;

import java.math.BigDecimal;
import java.time.Instant;

import com.codexleo.smartbank.common.error.InsufficientFundsException;
import com.codexleo.smartbank.common.error.InvalidRequestException;
import com.codexleo.smartbank.customer.Customer;
import com.codexleo.smartbank.ledger.EntryType;
import com.codexleo.smartbank.ledger.LedgerEntry;
import com.codexleo.smartbank.transfer.Transfer;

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
import jakarta.persistence.Version;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * A bank account. The balance has no setter: it changes only through {@link #credit} and
 * {@link #debit}, and each change produces the matching {@link LedgerEntry}.
 * So the balance and the ledger cannot drift apart.
 */
@Entity
@Table(name = "accounts")
public class Account {

    public static final String CURRENCY = "INR";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "account_number", nullable = false, length = 12, updatable = false)
    private String accountNumber;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "customer_id", nullable = false, updatable = false)
    private Customer customer;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "type", nullable = false, length = 20, updatable = false)
    private AccountType type;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 20)
    private AccountStatus status;

    /** Money is BigDecimal, never double: 0.1 + 0.2 must be exactly 0.30. */
    @Column(name = "balance", nullable = false, precision = 19, scale = 2)
    private BigDecimal balance;

    @Column(name = "currency", nullable = false, length = 3, updatable = false)
    private String currency;

    /** Optimistic locking: two concurrent updates from stale copies cannot both win. */
    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Account() {
        // for JPA
    }

    private Account(Customer customer, AccountType type, String accountNumber) {
        this.customer = customer;
        this.type = type;
        this.accountNumber = accountNumber;
        this.status = AccountStatus.ACTIVE;
        this.balance = BigDecimal.ZERO.setScale(2);
        this.currency = CURRENCY;
        this.createdAt = Instant.now();
    }

    public static Account open(Customer customer, AccountType type, String accountNumber) {
        if (customer == null || type == null || accountNumber == null) {
            throw new IllegalArgumentException("customer, type and accountNumber are required");
        }
        return new Account(customer, type, accountNumber);
    }

    /** Adds money and returns the ledger entry that records it. */
    public LedgerEntry credit(BigDecimal amount, String description) {
        return credit(amount, description, null);
    }

    /** Adds money as part of a transfer (or of nothing, when transfer is null). */
    public LedgerEntry credit(BigDecimal amount, String description, Transfer transfer) {
        requireActive();
        BigDecimal money = requireValidAmount(amount);
        BigDecimal newBalance = this.balance.add(money);
        // Build the entry first: if anything about it is invalid, the balance is untouched.
        LedgerEntry entry = LedgerEntry.record(
                this, EntryType.CREDIT, money, newBalance, description, transfer);
        this.balance = newBalance;
        return entry;
    }

    /**
     * Takes money out and returns the ledger entry that records it. Refused if the balance
     * is too low: there is no overdraft. The caller must hold a lock on this account's row,
     * otherwise two debits could both see the old balance (see TransferExecutor).
     */
    public LedgerEntry debit(BigDecimal amount, String description, Transfer transfer) {
        requireActive();
        BigDecimal money = requireValidAmount(amount);
        if (this.balance.compareTo(money) < 0) {
            throw new InsufficientFundsException(accountNumber);
        }
        BigDecimal newBalance = this.balance.subtract(money);
        LedgerEntry entry = LedgerEntry.record(
                this, EntryType.DEBIT, money, newBalance, description, transfer);
        this.balance = newBalance;
        return entry;
    }

    /**
     * Checks an amount of money: present, greater than zero, at most two decimal places
     * (paise). Returns it with exactly two decimal places, so 100 and 100.00 are stored
     * the same way.
     */
    public static BigDecimal requireValidAmount(BigDecimal amount) {
        if (amount == null) {
            throw new InvalidRequestException("Amount is required");
        }
        if (amount.signum() <= 0) {
            throw new InvalidRequestException("Amount must be greater than zero");
        }
        if (amount.stripTrailingZeros().scale() > 2) {
            throw new InvalidRequestException("Amount can have at most 2 decimal places");
        }
        return amount.setScale(2);
    }

    private void requireActive() {
        if (status != AccountStatus.ACTIVE) {
            throw new InvalidRequestException("Account " + accountNumber + " is " + status);
        }
    }

    public Long getId() {
        return id;
    }

    public String getAccountNumber() {
        return accountNumber;
    }

    public Customer getCustomer() {
        return customer;
    }

    public AccountType getType() {
        return type;
    }

    public AccountStatus getStatus() {
        return status;
    }

    public BigDecimal getBalance() {
        return balance;
    }

    public String getCurrency() {
        return currency;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
