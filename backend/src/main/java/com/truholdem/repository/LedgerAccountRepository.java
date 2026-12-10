package com.truholdem.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.truholdem.model.LedgerAccount;
import com.truholdem.model.LedgerAccountType;

@Repository
public interface LedgerAccountRepository extends JpaRepository<LedgerAccount, UUID> {

    Optional<LedgerAccount> findByAccountKey(String accountKey);

    List<LedgerAccount> findByUserId(UUID userId);

    List<LedgerAccount> findByType(LedgerAccountType type);

    List<LedgerAccount> findByUserIdIn(Collection<UUID> userIds);

    /**
     * Accounts whose kept balance is not the sum of their entries: what reconciliation reports.
     * Each row: account id, kept balance, sum of entries.
     */
    @Query("""
            select a.id, a.balance, coalesce(sum(e.amount), 0)
            from LedgerAccount a left join LedgerEntry e on e.account = a
            where a.type in :types
            group by a.id, a.balance
            having a.balance <> coalesce(sum(e.amount), 0)
            """)
    List<Object[]> findKeptBalancesNotMatchingEntries(@Param("types") Collection<LedgerAccountType> types);

    /** Every account of these types with the sum of its entries: account id, user, table, sum. */
    @Query("""
            select a.id, a.userId, a.tableId, coalesce(sum(e.amount), 0)
            from LedgerAccount a left join LedgerEntry e on e.account = a
            where a.type = :type
            group by a.id, a.userId, a.tableId
            """)
    List<Object[]> sumsByAccount(@Param("type") LedgerAccountType type);
}
