package com.truholdem.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.truholdem.model.ReconciliationRun;

@Repository
public interface ReconciliationRunRepository extends JpaRepository<ReconciliationRun, UUID> {

    List<ReconciliationRun> findAllByOrderByStartedAtDesc(Pageable page);

    @Query("select r from ReconciliationRun r left join fetch r.issues where r.id = :id")
    Optional<ReconciliationRun> findWithIssues(@Param("id") UUID id);
}
