package com.truholdem.repository;

import com.truholdem.model.Tournament;

import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface TournamentRepository extends JpaRepository<Tournament, UUID> {

    /**
     * The tournament, with its row locked until the transaction ends: every change to a
     * tournament takes this lock first, so changes from different requests -- and from
     * different server instances -- happen one after another. Waits up to five seconds.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "5000"))
    @Query("SELECT t FROM Tournament t WHERE t.id = :id")
    Optional<Tournament> findByIdForUpdate(@Param("id") UUID id);

    @Query("SELECT t FROM Tournament t WHERE t.status = 'REGISTERING' ORDER BY t.createdAt DESC")
    List<Tournament> findOpenTournaments();

    @Query("SELECT t FROM Tournament t WHERE t.status IN ('LATE_REGISTRATION', 'RUNNING', 'ON_BREAK', 'FINAL_TABLE', 'HEADS_UP') ORDER BY t.startTime DESC")
    List<Tournament> findRunningTournaments();

    @Query("SELECT t FROM Tournament t WHERE t.status = 'PAUSED' ORDER BY t.startTime DESC")
    List<Tournament> findPausedTournaments();

    List<Tournament> findTop20ByOrderByCreatedAtDesc();

    @Query("SELECT t FROM Tournament t WHERE t.status = 'COMPLETED' ORDER BY t.endTime DESC")
    List<Tournament> findRecentlyCompleted();

    @Query("SELECT t FROM Tournament t WHERE t.status = 'CANCELLED' ORDER BY t.createdAt DESC")
    List<Tournament> findCancelled();

    @Query("SELECT DISTINCT t FROM Tournament t JOIN t.registrations r WHERE r.playerId = :playerId ORDER BY t.createdAt DESC")
    List<Tournament> findByPlayerId(@Param("playerId") UUID playerId);

    @Query("SELECT t.id FROM Tournament t WHERE t.status IN ('LATE_REGISTRATION', 'RUNNING', 'PAUSED', 'ON_BREAK', 'FINAL_TABLE', 'HEADS_UP')")
    List<UUID> findIdsInProgress();

    @Query("SELECT t.id FROM Tournament t WHERE t.status = 'REGISTERING' AND t.scheduledStartTime IS NOT NULL AND t.scheduledStartTime <= :now")
    List<UUID> findIdsDueToStart(@Param("now") Instant now);
}
