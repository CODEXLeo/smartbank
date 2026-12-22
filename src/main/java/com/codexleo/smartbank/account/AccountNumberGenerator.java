package com.codexleo.smartbank.account;

import java.security.SecureRandom;

import org.springframework.stereotype.Component;

/**
 * Creates random 12-digit account numbers. Random rather than sequential, so that one
 * customer's number reveals nothing about anyone else's. The unique constraint on
 * account_number remains the real guarantee; the existence check only makes a clash
 * unlikely to reach it.
 */
@Component
public class AccountNumberGenerator {

    private static final long LOWEST = 100_000_000_000L; // 12 digits, no leading zero
    private static final long RANGE = 900_000_000_000L;
    private static final int MAX_ATTEMPTS = 5;

    private final SecureRandom random = new SecureRandom();
    private final AccountRepository accountRepository;

    public AccountNumberGenerator(AccountRepository accountRepository) {
        this.accountRepository = accountRepository;
    }

    public String next() {
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            String candidate = String.valueOf(LOWEST + random.nextLong(RANGE));
            if (!accountRepository.existsByAccountNumber(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("Could not find a free account number");
    }
}
