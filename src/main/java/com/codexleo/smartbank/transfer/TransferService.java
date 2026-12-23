package com.codexleo.smartbank.transfer;

import com.codexleo.smartbank.common.error.InvalidRequestException;
import com.codexleo.smartbank.transfer.dto.TransferRequest;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * Entry point for transfers. Deliberately not @Transactional itself: it calls
 * {@link TransferExecutor}, whose methods each run in their own transaction, and handles
 * the one race that a single transaction cannot handle by itself (two identical requests
 * arriving at the same moment).
 */
@Service
public class TransferService {

    static final int MAX_KEY_LENGTH = 64;

    private final TransferExecutor executor;

    public TransferService(TransferExecutor executor) {
        this.executor = executor;
    }

    public TransferResult transfer(Long customerId, TransferRequest request, String idempotencyKey) {
        String key = requireValidKey(idempotencyKey);

        // 1. A retry of a transfer that already happened: answer it, move nothing.
        var existing = executor.findExisting(customerId, request, key);
        if (existing.isPresent()) {
            return existing.get();
        }

        // 2. A new transfer.
        try {
            return executor.execute(customerId, request, key);
        } catch (DataIntegrityViolationException raceLost) {
            // 3. Another request with the same key committed between step 1 and step 2. The
            //    unique constraint on (customer_id, idempotency_key) rejected our insert and our
            //    transaction rolled back, so nothing moved twice. Answer with the winner's result.
            //    If no transfer with this key exists, the violation was something else: rethrow.
            return executor.findExisting(customerId, request, key).orElseThrow(() -> raceLost);
        }
    }

    private static String requireValidKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new InvalidRequestException("Idempotency-Key header is required");
        }
        String key = idempotencyKey.strip();
        if (key.length() > MAX_KEY_LENGTH) {
            throw new InvalidRequestException(
                    "Idempotency-Key must be at most " + MAX_KEY_LENGTH + " characters");
        }
        return key;
    }
}
