package com.truholdem.repository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.truholdem.model.LedgerTransaction;
import com.truholdem.model.LedgerTransactionKind;

/**
 * Searches are built as specifications from the filters actually given, so no query ever compares a
 * missing filter with {@code is null} -- which PostgreSQL refuses when it cannot tell the type.
 */
@Repository
public interface LedgerTransactionRepository extends JpaRepository<LedgerTransaction, UUID>,
        JpaSpecificationExecutor<LedgerTransaction> {

    Optional<LedgerTransaction> findByIdempotencyKey(String idempotencyKey);

    List<LedgerTransaction> findByDepositIdOrderByCreatedAtAsc(UUID depositId);

    List<LedgerTransaction> findByWithdrawalIdOrderByCreatedAtAsc(UUID withdrawalId);

    List<LedgerTransaction> findByReversesId(UUID reversesId);

    List<LedgerTransaction> findByKindIn(Collection<LedgerTransactionKind> kinds);

    /** Transactions whose entries do not add up to zero: transaction id and the sum. */
    @Query("""
            select t.id, coalesce(sum(e.amount), 0)
            from LedgerTransaction t left join LedgerEntry e on e.transaction = t
            group by t.id
            having coalesce(sum(e.amount), 0) <> 0
            """)
    List<Object[]> findUnbalanced();

    /** Transactions with fewer than two entries: a movement needs somewhere to come from and go to. */
    @Query("""
            select t.id, count(e.id)
            from LedgerTransaction t left join LedgerEntry e on e.transaction = t
            group by t.id
            having count(e.id) < 2
            """)
    List<Object[]> findWithTooFewEntries();

    /**
     * For every deposit: what each kind of its transactions did to players' available balances.
     * Rows: deposit id, kind, sum.
     */
    @Query("""
            select t.depositId, t.kind, sum(e.amount)
            from LedgerEntry e join e.transaction t join e.account a
            where t.depositId is not null and a.type = com.truholdem.model.LedgerAccountType.PLAYER_AVAILABLE
            group by t.depositId, t.kind
            """)
    List<Object[]> depositMovements();

    /**
     * For every withdrawal: what each kind of its transactions did to players' withdrawal holds.
     * Rows: withdrawal id, kind, sum.
     */
    @Query("""
            select t.withdrawalId, t.kind, sum(e.amount)
            from LedgerEntry e join e.transaction t join e.account a
            where t.withdrawalId is not null and a.type = com.truholdem.model.LedgerAccountType.PLAYER_WITHDRAWAL_HOLD
            group by t.withdrawalId, t.kind
            """)
    List<Object[]> withdrawalMovements();

    /** Rake taken to the house since a moment, by table and hand: table, hand, santim. */
    @Query("""
            select t.tableId, t.handNumber, sum(e.amount)
            from LedgerEntry e join e.transaction t join e.account a
            where t.kind = com.truholdem.model.LedgerTransactionKind.RAKE
              and a.type = com.truholdem.model.LedgerAccountType.HOUSE_RAKE
              and t.createdAt >= :since
            group by t.tableId, t.handNumber
            """)
    List<Object[]> rakeByHandSince(@Param("since") java.time.Instant since);

    /**
     * The rake the house took, by day, table and game type, over a range of business days: day,
     * table, game type, number of hands raked, santim. The one source of revenue figures.
     */
    @Query("""
            select t.businessDate, t.tableId, t.gameType, count(distinct t.id), sum(e.amount)
            from LedgerEntry e join e.transaction t join e.account a
            where t.kind = com.truholdem.model.LedgerTransactionKind.RAKE
              and a.type = com.truholdem.model.LedgerAccountType.HOUSE_RAKE
              and t.businessDate >= :from and t.businessDate <= :to
            group by t.businessDate, t.tableId, t.gameType
            """)
    List<Object[]> rakeFacts(@Param("from") LocalDate from, @Param("to") LocalDate to);

    /** All the rake each table has paid, ever: table, santim. */
    @Query("""
            select t.tableId, sum(e.amount)
            from LedgerEntry e join e.transaction t join e.account a
            where t.kind = com.truholdem.model.LedgerTransactionKind.RAKE
              and a.type = com.truholdem.model.LedgerAccountType.HOUSE_RAKE
            group by t.tableId
            """)
    List<Object[]> rakeByTable();

    /**
     * Money brought to real-money tables and taken away, by day and kind, over a range of
     * business days: day, kind, santim into the tables' escrow (negative for cash-outs), count.
     */
    @Query("""
            select t.businessDate, t.kind, sum(e.amount), count(distinct t.id)
            from LedgerEntry e join e.transaction t join e.account a
            where a.type = com.truholdem.model.LedgerAccountType.TABLE_ESCROW
              and t.kind in (com.truholdem.model.LedgerTransactionKind.BUY_IN,
                             com.truholdem.model.LedgerTransactionKind.REBUY,
                             com.truholdem.model.LedgerTransactionKind.TOP_UP,
                             com.truholdem.model.LedgerTransactionKind.CASH_OUT)
              and t.businessDate >= :from and t.businessDate <= :to
            group by t.businessDate, t.kind
            """)
    List<Object[]> tableMoneyByDay(@Param("from") LocalDate from, @Param("to") LocalDate to);

    /** What each day's transactions of a kind moved into an account type: day, kind, sum. */
    @Query("""
            select t.businessDate, t.kind, sum(e.amount)
            from LedgerEntry e join e.transaction t join e.account a
            where a.type = :accountType
              and t.businessDate >= :from and t.businessDate <= :to
            group by t.businessDate, t.kind
            order by t.businessDate
            """)
    List<Object[]> dailyTotals(@Param("accountType") com.truholdem.model.LedgerAccountType accountType,
                               @Param("from") LocalDate from, @Param("to") LocalDate to);
}
