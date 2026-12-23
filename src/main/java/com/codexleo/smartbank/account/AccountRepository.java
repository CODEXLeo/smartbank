package com.codexleo.smartbank.account;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AccountRepository extends JpaRepository<Account, Long> {

    /** Looks an account up only within one customer's accounts: the ownership check. */
    Optional<Account> findByAccountNumberAndCustomerId(String accountNumber, Long customerId);

    List<Account> findByCustomerIdOrderByCreatedAtAsc(Long customerId);

    boolean existsByAccountNumber(String accountNumber);

    /** Only the ID, without loading or locking the account. */
    @Query("select a.id from Account a where a.accountNumber = :accountNumber and a.customer.id = :customerId")
    Optional<Long> findIdByAccountNumberAndCustomerId(
            @Param("accountNumber") String accountNumber, @Param("customerId") Long customerId);

    @Query("select a.id from Account a where a.accountNumber = :accountNumber")
    Optional<Long> findIdByAccountNumber(@Param("accountNumber") String accountNumber);

    /**
     * Loads an account and locks its row until the transaction ends
     * (SQL: SELECT ... FOR UPDATE). Any other transaction that wants to lock the same row
     * waits. This is what stops two transfers from both reading the same old balance.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Account a where a.id = :id")
    Optional<Account> findByIdForUpdate(@Param("id") Long id);
}
