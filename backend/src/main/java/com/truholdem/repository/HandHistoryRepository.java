package com.truholdem.repository;

import com.truholdem.model.AveragePot;
import com.truholdem.model.HandHistory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Repository
public interface HandHistoryRepository extends JpaRepository<HandHistory, UUID> {

    
    List<HandHistory> findByGameIdOrderByHandNumberDesc(UUID gameId);

    
    Page<HandHistory> findByGameId(UUID gameId, Pageable pageable);

    
    @Query("SELECT h FROM HandHistory h JOIN h.players p WHERE p.playerId = :playerId ORDER BY h.playedAt DESC")
    List<HandHistory> findByPlayerId(@Param("playerId") UUID playerId);

    
    @Query("SELECT h FROM HandHistory h WHERE h.winnerName = :playerName ORDER BY h.playedAt DESC")
    List<HandHistory> findByWinnerName(@Param("playerName") String playerName);

    
    List<HandHistory> findTop50ByOrderByPlayedAtDesc();

    /** The readable history of one hand at one table, for the administrators' action timeline. */
    java.util.Optional<HandHistory> findFirstByGameIdAndHandNumber(UUID gameId, int handNumber);

    /**
     * The hands an account was dealt, newest first. A seat that was sitting out is in the
     * hand's list of seats, but holds no cards. Hands from before the account was kept are
     * found by its name.
     */
    @Query("SELECT h FROM HandHistory h JOIN h.players p "
            + "WHERE p.holeCard1Value IS NOT NULL "
            + "AND (p.userId = :userId OR (p.userId IS NULL AND p.playerName = :username)) "
            + "ORDER BY h.playedAt DESC")
    List<HandHistory> findDealtTo(@Param("userId") UUID userId, @Param("username") String username, Pageable page);

    /** The cash-table hands an account was dealt, newest first: tournament hands are kept apart. */
    @Query("SELECT h FROM HandHistory h JOIN h.players p "
            + "WHERE h.tournamentId IS NULL AND p.holeCard1Value IS NOT NULL "
            + "AND (p.userId = :userId OR (p.userId IS NULL AND p.playerName = :username)) "
            + "ORDER BY h.playedAt DESC")
    List<HandHistory> findCashDealtTo(@Param("userId") UUID userId, @Param("username") String username, Pageable page);

    /** The tournament hands an account was dealt, newest first; one tournament's when it is given. */
    @Query("SELECT h FROM HandHistory h JOIN h.players p "
            + "WHERE h.tournamentId IS NOT NULL AND (:tournamentId IS NULL OR h.tournamentId = :tournamentId) "
            + "AND p.holeCard1Value IS NOT NULL "
            + "AND (p.userId = :userId OR (p.userId IS NULL AND p.playerName = :username)) "
            + "ORDER BY h.playedAt DESC")
    List<HandHistory> findTournamentDealtTo(@Param("userId") UUID userId, @Param("username") String username,
                                            @Param("tournamentId") UUID tournamentId, Pageable page);

    
    List<HandHistory> findByPlayedAtBetween(LocalDateTime start, LocalDateTime end);

    
    long countByGameId(UUID gameId);

    
    List<HandHistory> findTop10ByOrderByFinalPotDesc();

    
    void deleteByGameId(UUID gameId);

    /**
     * The average pot at each of these tables, over the hands dealt there since a time. A
     * table with no hands since then has none.
     */
    @Query("SELECT new com.truholdem.model.AveragePot(h.gameId, AVG(h.finalPot)) FROM HandHistory h "
            + "WHERE h.gameId IN :gameIds AND h.playedAt >= :since GROUP BY h.gameId")
    List<AveragePot> findAveragePots(@Param("gameIds") Collection<UUID> gameIds, @Param("since") LocalDateTime since);
}
