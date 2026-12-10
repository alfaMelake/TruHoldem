package com.truholdem.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.truholdem.model.HandSettlement;

/** The permanent settlement records: written once per hand, never changed. */
@Repository
public interface HandSettlementRepository extends JpaRepository<HandSettlement, UUID> {

    Optional<HandSettlement> findByGameIdAndHandNumber(UUID gameId, int handNumber);

    boolean existsByGameIdAndHandNumber(UUID gameId, int handNumber);

    List<HandSettlement> findByGameIdOrderByHandNumberAsc(UUID gameId);

    /** The latest settlements across every table, newest first. */
    List<HandSettlement> findAllByOrderBySettledAtDesc(Pageable page);

    /** One table's settlements, its latest hand first. */
    List<HandSettlement> findByGameIdOrderByHandNumberDesc(UUID gameId, Pageable page);

    /** Cash hands settled in a time range: when, and whether for money. For counting hands by day. */
    @org.springframework.data.jpa.repository.Query("""
            select h.settledAt, h.moneyMode from HandSettlement h
            where h.tournamentId is null and h.settledAt >= :from and h.settledAt < :to
            """)
    List<Object[]> cashHandTimes(@org.springframework.data.repository.query.Param("from") java.time.Instant from,
                                 @org.springframework.data.repository.query.Param("to") java.time.Instant to);

    /** Cash hands per table in a time range: table, hands, rake recorded (chips), last hand's time. */
    @org.springframework.data.jpa.repository.Query("""
            select h.gameId, count(h), coalesce(sum(h.totalRake), 0), max(h.settledAt) from HandSettlement h
            where h.tournamentId is null and h.settledAt >= :from and h.settledAt < :to
            group by h.gameId
            """)
    List<Object[]> cashHandsByTable(@org.springframework.data.repository.query.Param("from") java.time.Instant from,
                                    @org.springframework.data.repository.query.Param("to") java.time.Instant to);

    /** Cash hands per player in a time range: user, hands dealt in. */
    @org.springframework.data.jpa.repository.Query("""
            select s.userId, count(h) from HandSettlement h join h.seats s
            where h.tournamentId is null and s.userId is not null
              and h.settledAt >= :from and h.settledAt < :to
            group by s.userId
            """)
    List<Object[]> cashHandsByPlayer(@org.springframework.data.repository.query.Param("from") java.time.Instant from,
                                     @org.springframework.data.repository.query.Param("to") java.time.Instant to);

    /** Every cash hand ever settled at each table: table, hands, last hand's time. */
    @org.springframework.data.jpa.repository.Query("""
            select h.gameId, count(h), max(h.settledAt) from HandSettlement h
            where h.tournamentId is null group by h.gameId
            """)
    List<Object[]> allCashHandsByTable();

    /** Cash hands one player was dealt into, newest first. */
    @org.springframework.data.jpa.repository.Query("""
            select h from HandSettlement h join h.seats s
            where s.userId = :userId and h.tournamentId is null order by h.settledAt desc
            """)
    List<HandSettlement> findCashHandsOf(@org.springframework.data.repository.query.Param("userId") UUID userId,
                                         Pageable page);

    /** How many cash hands each of these players has been dealt into: user, hands. */
    @org.springframework.data.jpa.repository.Query("""
            select s.userId, count(h) from HandSettlement h join h.seats s
            where h.tournamentId is null and s.userId in :userIds
            group by s.userId
            """)
    List<Object[]> cashHandsOf(@org.springframework.data.repository.query.Param("userIds") java.util.Collection<UUID> userIds);

    /** How many cash hands a player has been dealt into. */
    @org.springframework.data.jpa.repository.Query("""
            select count(h) from HandSettlement h join h.seats s where s.userId = :userId and h.tournamentId is null
            """)
    long countCashHandsOf(@org.springframework.data.repository.query.Param("userId") UUID userId);

    /**
     * Real-money hands settled since a moment, with their rake: id, table, hand number, rake (chips).
     */
    @org.springframework.data.jpa.repository.Query("""
            select h.id, h.gameId, h.handNumber, h.totalRake, h.settledAt from HandSettlement h
            where h.moneyMode = com.truholdem.model.TableMoneyMode.REAL and h.settledAt >= :since
            """)
    List<Object[]> realHandsSince(@org.springframework.data.repository.query.Param("since") java.time.Instant since);

    /**
     * What a run of hands did to one seat's stack: everything it won and got back, less
     * everything it put in, over the hands after {@code afterHand} up to {@code toHand}.
     */
    @org.springframework.data.jpa.repository.Query("""
            select coalesce(sum(s.won + s.refunded - s.liveContribution - s.deadContribution), 0)
            from HandSettlement h join h.seats s
            where h.gameId = :gameId and s.playerId = :playerId
              and h.handNumber > :afterHand and h.handNumber <= :toHand
            """)
    long netForSeat(@org.springframework.data.repository.query.Param("gameId") UUID gameId,
                    @org.springframework.data.repository.query.Param("playerId") UUID playerId,
                    @org.springframework.data.repository.query.Param("afterHand") int afterHand,
                    @org.springframework.data.repository.query.Param("toHand") int toHand);
}
