package com.codexleo.smartbank.ledger;

import java.time.Instant;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, Long> {

    /**
     * Newest first; the ID breaks ties between entries created in the same microsecond.
     *
     * <p>"left join fetch e.transfer" loads each entry's transfer in the same query. Without
     * it, reading the transfer reference of 20 entries would run 20 extra queries (the N+1
     * problem). A fetch join cannot be counted, so the page count has its own query.
     */
    @Query(value = """
            select e from LedgerEntry e
            left join fetch e.transfer
            where e.account.id = :accountId
              and e.createdAt >= :fromInclusive
              and e.createdAt < :toExclusive
            order by e.createdAt desc, e.id desc
            """,
            countQuery = """
            select count(e) from LedgerEntry e
            where e.account.id = :accountId
              and e.createdAt >= :fromInclusive
              and e.createdAt < :toExclusive
            """)
    Page<LedgerEntry> findStatement(
            @Param("accountId") Long accountId,
            @Param("fromInclusive") Instant fromInclusive,
            @Param("toExclusive") Instant toExclusive,
            Pageable pageable);

    /** The sender's side of a transfer, used to answer a retried request. */
    @Query("select e from LedgerEntry e where e.transfer.id = :transferId and e.entryType = :entryType")
    Optional<LedgerEntry> findByTransferAndType(
            @Param("transferId") Long transferId,
            @Param("entryType") EntryType entryType);
}
