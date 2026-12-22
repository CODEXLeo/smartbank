package com.codexleo.smartbank.account;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AccountRepository extends JpaRepository<Account, Long> {

    /** Looks an account up only within one customer's accounts: the ownership check. */
    Optional<Account> findByAccountNumberAndCustomerId(String accountNumber, Long customerId);

    List<Account> findByCustomerIdOrderByCreatedAtAsc(Long customerId);

    boolean existsByAccountNumber(String accountNumber);
}
