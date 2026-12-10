package com.truholdem.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.truholdem.model.TableSession;

@Repository
public interface TableSessionRepository extends JpaRepository<TableSession, UUID>, JpaSpecificationExecutor<TableSession> {

    List<TableSession> findByStatus(TableSession.Status status);

    List<TableSession> findByUserIdOrderByStartedAtDesc(UUID userId, Pageable page);

    List<TableSession> findByTableIdAndStatus(UUID tableId, TableSession.Status status);

    /** Sessions that ended since a moment: for checking each one balances. */
    List<TableSession> findByStatusAndEndedAtGreaterThanEqual(TableSession.Status status, Instant since);

    /** Sessions at any moment of a time range: begun before its end, and not ended before its start. */
    @Query("select s from TableSession s where s.startedAt < :to and (s.endedAt is null or s.endedAt >= :from)")
    List<TableSession> overlapping(@Param("from") Instant from, @Param("to") Instant to);

    /** Each of these players' first session ever: user, when. */
    @Query("select s.userId, min(s.startedAt) from TableSession s where s.userId in :userIds group by s.userId")
    List<Object[]> firstSessions(@Param("userIds") Collection<UUID> userIds);

    /** Players who have played cash games, newest activity first: user, username, sessions, last start. */
    @Query("""
            select s.userId, max(s.username), count(s), max(s.startedAt) from TableSession s
            group by s.userId order by max(s.startedAt) desc
            """)
    List<Object[]> playersByActivity(Pageable page);

    /** As {@link #playersByActivity}, only players whose name (lower case) matches a LIKE pattern. */
    @Query("""
            select s.userId, max(s.username), count(s), max(s.startedAt) from TableSession s
            where lower(s.username) like :pattern
            group by s.userId order by max(s.startedAt) desc
            """)
    List<Object[]> playersNamed(@Param("pattern") String pattern, Pageable page);

    /** These players' sessions of any kind: user, sessions, last start. */
    @Query("select s.userId, count(s), max(s.startedAt) from TableSession s where s.userId in :userIds group by s.userId")
    List<Object[]> activityOf(@Param("userIds") Collection<UUID> userIds);

    /** Per player: sessions, chips brought in, chips taken away (closed sessions only). */
    @Query("""
            select s.userId, count(s), coalesce(sum(s.boughtIn), 0), coalesce(sum(s.cashedOut), 0)
            from TableSession s
            where s.userId in :userIds and s.status = com.truholdem.model.TableSession.Status.CLOSED
              and s.moneyMode = com.truholdem.model.TableMoneyMode.REAL
            group by s.userId
            """)
    List<Object[]> realTotalsByUser(@Param("userIds") Collection<UUID> userIds);
}
