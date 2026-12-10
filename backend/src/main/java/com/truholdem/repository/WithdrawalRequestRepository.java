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

import com.truholdem.model.WithdrawalRequest;
import com.truholdem.model.WithdrawalStatus;

import jakarta.persistence.LockModeType;

@Repository
public interface WithdrawalRequestRepository extends JpaRepository<WithdrawalRequest, UUID>,
        JpaSpecificationExecutor<WithdrawalRequest> {

    /** The request, locked until the transaction ends: one step at a time. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select w from WithdrawalRequest w where w.id = :id")
    Optional<WithdrawalRequest> findForUpdate(@Param("id") UUID id);

    Optional<WithdrawalRequest> findByUserIdAndClientKey(UUID userId, String clientKey);

    Optional<WithdrawalRequest> findByPayoutPaymentKey(String payoutPaymentKey);

    long countByUserIdAndStatusIn(UUID userId, Collection<WithdrawalStatus> statuses);

    List<WithdrawalRequest> findByUserIdOrderByCreatedAtDesc(UUID userId, Pageable page);

    List<WithdrawalRequest> findByStatusIn(Collection<WithdrawalStatus> statuses);

    /** What each player has asked for and not yet been paid or given back: user id, sum. */
    @Query("""
            select w.userId, sum(w.amount) from WithdrawalRequest w
            where w.status in :statuses group by w.userId
            """)
    List<Object[]> heldByUser(@Param("statuses") Collection<WithdrawalStatus> statuses);

    @Query("select coalesce(sum(w.amount), 0) from WithdrawalRequest w where w.userId = :userId and w.status in :statuses")
    long sumByUserAndStatuses(@Param("userId") UUID userId, @Param("statuses") Collection<WithdrawalStatus> statuses);

    @Query("select w.status, count(w), coalesce(sum(w.amount), 0) from WithdrawalRequest w group by w.status")
    List<Object[]> countsByStatus();
}
