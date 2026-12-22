package com.codexleo.smartbank.common.error;

/** The request clashes with existing data, such as an email that is already registered. */
public class ConflictException extends RuntimeException {

    public ConflictException(String message) {
        super(message);
    }
}
