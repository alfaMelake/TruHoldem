package com.truholdem.repository;

import com.truholdem.model.TournamentTable;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface TournamentTableRepository extends JpaRepository<TournamentTable, UUID> {

    @Query("SELECT t FROM TournamentTable t WHERE t.tournament.id = :tournamentId AND t.isActive = true ORDER BY t.tableNumber ASC")
    List<TournamentTable> findActiveTablesByTournament(@Param("tournamentId") UUID tournamentId);
}
