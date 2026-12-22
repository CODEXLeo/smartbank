package com.codexleo.smartbank.security;

import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Reads the logged-in customer's ID from the verified token.
 *
 * <p>The ID always comes from the token, never from the URL or the request body, so a
 * customer cannot act on someone else's data by changing a number in the request.
 */
public final class CurrentCustomer {

    private CurrentCustomer() {
    }

    public static Long id(Jwt jwt) {
        return Long.valueOf(jwt.getSubject());
    }
}
