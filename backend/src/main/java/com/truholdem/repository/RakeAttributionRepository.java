package com.truholdem.repository;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.truholdem.model.RakeAttribution;

@Repository
public interface RakeAttributionRepository extends JpaRepository<RakeAttribution, UUID> {

    List<RakeAttribution> findBySettlementId(UUID settlementId);

    /** Rake attributed to each player over a range of days: user id, chips, hands. */
    @Query("""
            select a.userId, sum(a.amount), count(a)
            from RakeAttribution a
            where a.businessDate >= :from and a.businessDate <= :to
            group by a.userId
            order by sum(a.amount) desc
            """)
    List<Object[]> byPlayer(@Param("from") LocalDate from, @Param("to") LocalDate to, Pageable page);

    /** All the rake ever attributed to each of these players: user id, chips. */
    @Query("select a.userId, coalesce(sum(a.amount), 0) from RakeAttribution a where a.userId in :userIds group by a.userId")
    List<Object[]> totalsFor(@Param("userIds") java.util.Collection<UUID> userIds);
}
