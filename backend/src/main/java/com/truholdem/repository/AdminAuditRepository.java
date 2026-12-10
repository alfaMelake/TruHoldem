package com.truholdem.repository;

import com.truholdem.model.AdminAuditRecord;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface AdminAuditRepository extends JpaRepository<AdminAuditRecord, UUID> {

    List<AdminAuditRecord> findByTournamentIdOrderByCreatedAtDesc(UUID tournamentId, Pageable page);

    List<AdminAuditRecord> findAllByOrderByCreatedAtDesc(Pageable page);

    List<AdminAuditRecord> findByTargetIdOrderByCreatedAtDesc(UUID targetId, Pageable page);
}
