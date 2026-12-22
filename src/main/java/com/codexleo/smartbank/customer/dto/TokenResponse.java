package com.codexleo.smartbank.customer.dto;

public record TokenResponse(String accessToken, String tokenType, long expiresInSeconds) {
}
