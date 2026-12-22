package com.codexleo.smartbank.account;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import com.codexleo.smartbank.account.dto.AccountResponse;
import com.codexleo.smartbank.account.dto.LedgerEntryResponse;
import com.codexleo.smartbank.account.dto.OpenAccountRequest;
import com.codexleo.smartbank.account.dto.StatementResponse;
import com.codexleo.smartbank.common.BankProperties;
import com.codexleo.smartbank.common.error.InvalidRequestException;
import com.codexleo.smartbank.common.error.NotFoundException;
import com.codexleo.smartbank.customer.Customer;
import com.codexleo.smartbank.customer.CustomerRepository;
import com.codexleo.smartbank.ledger.LedgerEntry;
import com.codexleo.smartbank.ledger.LedgerEntryRepository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService {

    static final int DEFAULT_STATEMENT_DAYS = 30;
    static final int MAX_PAGE_SIZE = 100;

    private final AccountRepository accountRepository;
    private final CustomerRepository customerRepository;
    private final LedgerEntryRepository ledgerEntryRepository;
    private final AccountNumberGenerator accountNumberGenerator;
    private final ZoneId bankZone;

    public AccountService(
            AccountRepository accountRepository,
            CustomerRepository customerRepository,
            LedgerEntryRepository ledgerEntryRepository,
            AccountNumberGenerator accountNumberGenerator,
            BankProperties bankProperties) {
        this.accountRepository = accountRepository;
        this.customerRepository = customerRepository;
        this.ledgerEntryRepository = ledgerEntryRepository;
        this.accountNumberGenerator = accountNumberGenerator;
        this.bankZone = bankProperties.timeZone();
    }

    /**
     * Opens an account and, if asked, records the opening deposit. One transaction:
     * either the account and its first ledger entry both exist, or neither does.
     */
    @Transactional
    public AccountResponse open(Long customerId, OpenAccountRequest request) {
        Customer owner = customerRepository.findById(customerId)
                .orElseThrow(() -> new NotFoundException("Customer not found"));

        Account account = Account.open(owner, request.type(), accountNumberGenerator.next());
        accountRepository.save(account);

        BigDecimal deposit = request.initialDeposit();
        if (deposit != null && deposit.signum() > 0) {
            LedgerEntry entry = account.credit(deposit, "Opening deposit");
            ledgerEntryRepository.save(entry);
        }
        return AccountResponse.from(account);
    }

    @Transactional(readOnly = true)
    public List<AccountResponse> listMine(Long customerId) {
        return accountRepository.findByCustomerIdOrderByCreatedAtAsc(customerId).stream()
                .map(AccountResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public AccountResponse getMine(Long customerId, String accountNumber) {
        return AccountResponse.from(findOwned(customerId, accountNumber));
    }

    @Transactional(readOnly = true)
    public StatementResponse statement(
            Long customerId, String accountNumber, LocalDate from, LocalDate to, int page, int size) {
        if (page < 0) {
            throw new InvalidRequestException("Page must be 0 or more");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new InvalidRequestException("Size must be between 1 and " + MAX_PAGE_SIZE);
        }
        LocalDate end = (to != null) ? to : LocalDate.now(bankZone);
        LocalDate start = (from != null) ? from : end.minusDays(DEFAULT_STATEMENT_DAYS);
        if (start.isAfter(end)) {
            throw new InvalidRequestException("'from' must not be after 'to'");
        }

        Account account = findOwned(customerId, accountNumber);

        // Whole days in the bank's time zone: [start 00:00, day after end 00:00).
        Instant fromInclusive = start.atStartOfDay(bankZone).toInstant();
        Instant toExclusive = end.plusDays(1).atStartOfDay(bankZone).toInstant();

        Page<LedgerEntry> entries = ledgerEntryRepository.findStatement(
                account.getId(), fromInclusive, toExclusive, PageRequest.of(page, size));

        return new StatementResponse(
                account.getAccountNumber(),
                start,
                end,
                page,
                size,
                entries.getTotalElements(),
                entries.getTotalPages(),
                entries.getContent().stream().map(LedgerEntryResponse::from).toList());
    }

    /**
     * Someone else's account gets the same 404 as a number that does not exist, so the
     * API never confirms which account numbers are real.
     */
    private Account findOwned(Long customerId, String accountNumber) {
        return accountRepository.findByAccountNumberAndCustomerId(accountNumber, customerId)
                .orElseThrow(() -> new NotFoundException("Account not found: " + accountNumber));
    }
}
