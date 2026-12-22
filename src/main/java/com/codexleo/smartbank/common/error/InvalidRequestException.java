package com.codexleo.smartbank.common.error;

/**
 * A business rule rejected the request (a zero amount, a date range the wrong way round).
 * A dedicated type, rather than IllegalArgumentException, so that only our own rule
 * violations become 400 and a programming error anywhere else still shows up as a 500.
 */
public class InvalidRequestException extends RuntimeException {

    public InvalidRequestException(String message) {
        super(message);
    }
}
