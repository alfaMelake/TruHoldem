package com.truholdem.repository;

import com.truholdem.model.Game;
import com.truholdem.model.TableStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Repository
public interface GameRepository extends JpaRepository<Game, UUID> {

    /**
     * Tables in the given lifecycle states, newest first. Used by the lobby to list
     * tables a player can sit down at.
     */
    List<Game> findByTableStatusInOrderByCreatedAtDesc(Collection<TableStatus> statuses);

    /** Cash tables only: tournament tables are seated by their tournament, not the lobby. */
    List<Game> findByTableStatusInAndTournamentIdIsNullOrderByCreatedAtDesc(Collection<TableStatus> statuses);
}
