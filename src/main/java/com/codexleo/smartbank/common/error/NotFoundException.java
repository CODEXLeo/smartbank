package com.codexleo.smartbank.common.error;

/** The requested resource does not exist, or exists but belongs to someone else. */
public class NotFoundException extends RuntimeException {

    public NotFoundException(String message) {
        super(message);
    }
}
