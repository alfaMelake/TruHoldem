package com.truholdem.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.truholdem.model.DepositRequest;
import com.truholdem.model.DepositStatus;
import com.truholdem.model.PaymentMethod;

import jakarta.persistence.LockModeType;

@Repository
public interface DepositRequestRepository extends JpaRepository<DepositRequest, UUID>,
        JpaSpecificationExecutor<DepositRequest> {

    /** The request, locked until the transaction ends: one decision at a time. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from DepositRequest d where d.id = :id")
    Optional<DepositRequest> findForUpdate(@Param("id") UUID id);

    Optional<DepositRequest> findByUserIdAndClientKey(UUID userId, String clientKey);

    Optional<DepositRequest> findByApprovedPaymentKey(String approvedPaymentKey);

    long countByUserIdAndStatus(UUID userId, DepositStatus status);

    List<DepositRequest> findByUserIdOrderByCreatedAtDesc(UUID userId, Pageable page);

    /** Every request naming this payment: what a reviewer should see before approving. */
    List<DepositRequest> findByMethodAndProviderReference(PaymentMethod method, String providerReference);

    List<DepositRequest> findByProviderReferenceIn(Collection<String> providerReferences);

    @Query("select coalesce(sum(d.amount), 0) from DepositRequest d where d.userId = :userId and d.status in :statuses")
    long sumByUserAndStatuses(@Param("userId") UUID userId, @Param("statuses") Collection<DepositStatus> statuses);

    @Query("select coalesce(sum(d.amount), 0) from DepositRequest d where d.userId = :userId and d.status = :status")
    long sumByUserAndStatus(@Param("userId") UUID userId, @Param("status") DepositStatus status);

    List<DepositRequest> findByStatus(DepositStatus status);

    List<DepositRequest> findByStatusIn(Collection<DepositStatus> statuses);

    @Query("select d.status, count(d), coalesce(sum(d.amount), 0) from DepositRequest d group by d.status")
    List<Object[]> countsByStatus();
}
