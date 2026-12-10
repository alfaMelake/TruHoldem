package com.truholdem.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.truholdem.model.PaymentEvidence;

@Repository
public interface PaymentEvidenceRepository extends JpaRepository<PaymentEvidence, UUID> {

    long countByDepositId(UUID depositId);

    /** A deposit's files without their contents: id, name, type, size, when. */
    @Query("""
            select p.id, p.fileName, p.contentType, p.sizeBytes, p.createdAt
            from PaymentEvidence p where p.depositId = :depositId order by p.createdAt
            """)
    List<Object[]> listFor(@Param("depositId") UUID depositId);

    boolean existsByDepositIdAndSha256(UUID depositId, String sha256);

    /** How many files each of these requests carries: deposit id, count. */
    @Query("select p.depositId, count(p) from PaymentEvidence p where p.depositId in :ids group by p.depositId")
    List<Object[]> countsFor(@Param("ids") java.util.Collection<UUID> depositIds);
}
