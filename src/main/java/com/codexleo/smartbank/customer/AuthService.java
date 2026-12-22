package com.codexleo.smartbank.customer;

import com.codexleo.smartbank.common.error.ConflictException;
import com.codexleo.smartbank.customer.dto.CustomerResponse;
import com.codexleo.smartbank.customer.dto.LoginRequest;
import com.codexleo.smartbank.customer.dto.RegisterRequest;
import com.codexleo.smartbank.customer.dto.TokenResponse;
import com.codexleo.smartbank.security.TokenService;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    /** One message for both cases, so the API never reveals which emails are registered. */
    private static final String INVALID_LOGIN = "Invalid email or password";

    private final CustomerRepository customerRepository;
    private final PasswordEncoder passwordEncoder;
    private final TokenService tokenService;

    public AuthService(
            CustomerRepository customerRepository,
            PasswordEncoder passwordEncoder,
            TokenService tokenService) {
        this.customerRepository = customerRepository;
        this.passwordEncoder = passwordEncoder;
        this.tokenService = tokenService;
    }

    /*
     * Deliberately not @Transactional. Two people registering the same email at the same
     * moment can both pass the existsByEmail check; the database's unique constraint then
     * rejects the second insert. Inside an outer transaction that failure would mark the
     * whole transaction rollback-only and surface as an unrelated error at commit time.
     * Without one, saveAndFlush runs in its own transaction and the failure can be caught
     * right here and reported as a clean 409.
     */
    public CustomerResponse register(RegisterRequest request) {
        String email = Customer.normalizeEmail(request.email());
        if (customerRepository.existsByEmail(email)) {
            throw new ConflictException("Email is already registered");
        }

        Customer customer = Customer.register(
                request.fullName(), email, passwordEncoder.encode(request.password()));
        try {
            return CustomerResponse.from(customerRepository.saveAndFlush(customer));
        } catch (DataIntegrityViolationException raceLost) {
            throw new ConflictException("Email is already registered");
        }
    }

    @Transactional(readOnly = true)
    public TokenResponse login(LoginRequest request) {
        Customer customer = customerRepository
                .findByEmail(Customer.normalizeEmail(request.email()))
                .orElseThrow(() -> new BadCredentialsException(INVALID_LOGIN));

        if (!passwordEncoder.matches(request.password(), customer.getPasswordHash())) {
            throw new BadCredentialsException(INVALID_LOGIN);
        }
        return tokenService.issueFor(customer);
    }
}
