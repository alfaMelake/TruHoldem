package com.truholdem.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.truholdem.model.LedgerEntry;

@Repository
public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, UUID> {

    /** The balance of an account as its entries make it. */
    @Query("select coalesce(sum(e.amount), 0) from LedgerEntry e where e.account.id = :accountId")
    long sumFor(@Param("accountId") UUID accountId);

    @Query("select e from LedgerEntry e join fetch e.account where e.transaction.id in :ids order by e.entryOrder")
    List<LedgerEntry> findByTransactionIds(@Param("ids") List<UUID> ids);
}
