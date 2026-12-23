package com.codexleo.smartbank.common.error;

/** The account does not have enough money for this debit. There is no overdraft. */
public class InsufficientFundsException extends RuntimeException {

    public InsufficientFundsException(String accountNumber) {
        super("Insufficient funds in account " + accountNumber);
    }
}
