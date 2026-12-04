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
}
