package com.codexleo.smartbank.customer.dto;

import java.time.Instant;

import com.codexleo.smartbank.customer.Customer;

/** What the API shows about a customer. The password hash is deliberately not in it. */
public record CustomerResponse(Long id, String fullName, String email, Instant registeredAt) {

    public static CustomerResponse from(Customer customer) {
        return new CustomerResponse(
                customer.getId(), customer.getFullName(), customer.getEmail(), customer.getCreatedAt());
    }
}
