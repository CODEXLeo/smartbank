package com.codexleo.smartbank.ledger;

import java.time.Instant;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, Long> {

    /** Newest first; the ID breaks ties between entries created in the same microsecond. */
    @Query("""
            select e from LedgerEntry e
            where e.account.id = :accountId
              and e.createdAt >= :fromInclusive
              and e.createdAt < :toExclusive
            order by e.createdAt desc, e.id desc
            """)
    Page<LedgerEntry> findStatement(
            @Param("accountId") Long accountId,
            @Param("fromInclusive") Instant fromInclusive,
            @Param("toExclusive") Instant toExclusive,
            Pageable pageable);
}
