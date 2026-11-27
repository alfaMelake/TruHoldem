package com.truholdem.repository;

import com.truholdem.model.TournamentEventRecord;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface TournamentEventRecordRepository extends JpaRepository<TournamentEventRecord, UUID> {

    /** A tournament's events after a sequence number, oldest first. */
    List<TournamentEventRecord> findByTournamentIdAndSequenceGreaterThanOrderBySequenceAsc(UUID tournamentId, long after,
                                                                                         Pageable page);

    /** A tournament's latest events, newest first. */
    List<TournamentEventRecord> findByTournamentIdOrderBySequenceDesc(UUID tournamentId, Pageable page);
}
