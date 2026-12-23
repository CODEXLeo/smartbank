package com.codexleo.smartbank.transfer;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.Optional;

import com.codexleo.smartbank.account.Account;
import com.codexleo.smartbank.account.AccountRepository;
import com.codexleo.smartbank.common.error.ConflictException;
import com.codexleo.smartbank.common.error.InvalidRequestException;
import com.codexleo.smartbank.common.error.NotFoundException;
import com.codexleo.smartbank.ledger.EntryType;
import com.codexleo.smartbank.ledger.LedgerEntry;
import com.codexleo.smartbank.ledger.LedgerEntryRepository;
import com.codexleo.smartbank.transfer.dto.TransferRequest;
import com.codexleo.smartbank.transfer.dto.TransferResponse;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The transactional part of a transfer. It is a separate bean from {@link TransferService}
 * on purpose: Spring applies @Transactional through a proxy, so a method only gets a
 * transaction when it is called from another bean. TransferService needs to catch a failure
 * from this transaction after it has rolled back, which it can only do from outside it.
 */
@Service
public class TransferExecutor {

    private final AccountRepository accountRepository;
    private final TransferRepository transferRepository;
    private final LedgerEntryRepository ledgerEntryRepository;

    public TransferExecutor(
            AccountRepository accountRepository,
            TransferRepository transferRepository,
            LedgerEntryRepository ledgerEntryRepository) {
        this.accountRepository = accountRepository;
        this.transferRepository = transferRepository;
        this.ledgerEntryRepository = ledgerEntryRepository;
    }

    /**
     * Moves the money: one debit, one credit, two ledger entries and the transfer record,
     * all in one database transaction. Either all of it is saved or none of it.
     */
    @Transactional
    public TransferResult execute(Long customerId, TransferRequest request, String idempotencyKey) {
        if (request.fromAccountNumber().equals(request.toAccountNumber())) {
            throw new InvalidRequestException("Cannot transfer to the same account");
        }
        BigDecimal amount = Account.requireValidAmount(request.amount());
        String note = normalizeNote(request.note());

        // The source must belong to the caller; the destination can be anyone's account.
        Long fromId = accountRepository
                .findIdByAccountNumberAndCustomerId(request.fromAccountNumber(), customerId)
                .orElseThrow(() -> new NotFoundException("Account not found: " + request.fromAccountNumber()));
        Long toId = accountRepository.findIdByAccountNumber(request.toAccountNumber())
                .orElseThrow(() -> new NotFoundException("Account not found: " + request.toAccountNumber()));

        // Lock both rows, always the lower ID first. If a transfer A->B locked A then B while
        // a transfer B->A locked B then A, each would wait for the other forever (a deadlock).
        // With one fixed order, both try A first, so one simply waits for the other.
        Account lockedFirst = accountRepository.findByIdForUpdate(Math.min(fromId, toId)).orElseThrow();
        Account lockedSecond = accountRepository.findByIdForUpdate(Math.max(fromId, toId)).orElseThrow();
        Account from = lockedFirst.getId().equals(fromId) ? lockedFirst : lockedSecond;
        Account to = (from == lockedFirst) ? lockedSecond : lockedFirst;

        // Saved and flushed before any money moves. If another request with the same
        // idempotency key got here first, the unique constraint fails right here and the
        // whole transaction rolls back before a single paisa has moved.
        Transfer transfer = transferRepository.saveAndFlush(
                Transfer.record(customerId, idempotencyKey, from, to, amount, note));

        String suffix = (note == null) ? "" : " - " + note;
        LedgerEntry debit = from.debit(amount, "Transfer to " + to.getAccountNumber() + suffix, transfer);
        LedgerEntry credit = to.credit(amount, "Transfer from " + from.getAccountNumber() + suffix, transfer);
        ledgerEntryRepository.save(debit);
        ledgerEntryRepository.save(credit);

        return new TransferResult(toResponse(transfer, debit.getBalanceAfter()), false);
    }

    /**
     * Looks for a transfer this customer already made with this key. If there is one and it
     * matches the request, it is returned again instead of moving the money twice. If the
     * key was used for a different transfer, that is a client error: 409.
     */
    @Transactional(readOnly = true)
    public Optional<TransferResult> findExisting(Long customerId, TransferRequest request, String idempotencyKey) {
        return transferRepository.findByCustomerAndKey(customerId, idempotencyKey).map(existing -> {
            boolean sameRequest =
                    existing.getFromAccount().getAccountNumber().equals(request.fromAccountNumber())
                    && existing.getToAccount().getAccountNumber().equals(request.toAccountNumber())
                    && request.amount() != null
                    && existing.getAmount().compareTo(request.amount()) == 0
                    && Objects.equals(existing.getNote(), normalizeNote(request.note()));
            if (!sameRequest) {
                throw new ConflictException(
                        "Idempotency-Key '" + idempotencyKey + "' was already used for a different transfer");
            }
            BigDecimal fromBalanceAfter = ledgerEntryRepository
                    .findByTransferAndType(existing.getId(), EntryType.DEBIT)
                    .map(LedgerEntry::getBalanceAfter)
                    .orElseThrow();
            return new TransferResult(toResponse(existing, fromBalanceAfter), true);
        });
    }

    private static String normalizeNote(String note) {
        return (note == null || note.isBlank()) ? null : note.strip();
    }

    private static TransferResponse toResponse(Transfer transfer, BigDecimal fromBalanceAfter) {
        return new TransferResponse(
                transfer.getReference(),
                transfer.getFromAccount().getAccountNumber(),
                transfer.getToAccount().getAccountNumber(),
                transfer.getAmount(),
                transfer.getNote(),
                fromBalanceAfter,
                transfer.getCreatedAt());
    }
}
