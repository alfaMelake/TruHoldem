package com.truholdem.repository;

import com.truholdem.model.TournamentRegistration;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface TournamentRegistrationRepository extends JpaRepository<TournamentRegistration, UUID> {

    /** Every entry a player has made, in every tournament, newest first: their tournament history. */
    List<TournamentRegistration> findByPlayerIdOrderByRegisteredAtDesc(UUID playerId);
}
