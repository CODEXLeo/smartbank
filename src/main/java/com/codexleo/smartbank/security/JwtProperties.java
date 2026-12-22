package com.codexleo.smartbank.security;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Settings for the access tokens this application issues and checks. */
@ConfigurationProperties(prefix = "smartbank.jwt")
public record JwtProperties(String issuer, Duration ttl, String secret) {

    public JwtProperties {
        if (issuer == null || issuer.isBlank()) {
            issuer = "smartbank";
        }
        if (ttl == null) {
            ttl = Duration.ofMinutes(15);
        }
        // HMAC-SHA256 is only as strong as its key; a short key can be brute-forced.
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException(
                    "smartbank.jwt.secret must be at least 32 bytes long for HS256");
        }
    }
}
