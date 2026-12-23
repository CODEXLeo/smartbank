package com.codexleo.smartbank.transfer;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TransferRepository extends JpaRepository<Transfer, Long> {

    /** Both accounts are fetched in the same query, so reading them later costs nothing. */
    @Query("""
            select t from Transfer t
            join fetch t.fromAccount
            join fetch t.toAccount
            where t.customerId = :customerId and t.idempotencyKey = :idempotencyKey
            """)
    Optional<Transfer> findByCustomerAndKey(
            @Param("customerId") Long customerId,
            @Param("idempotencyKey") String idempotencyKey);
}
