package com.truholdem.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.truholdem.model.PaymentRequestEvent;

@Repository
public interface PaymentRequestEventRepository extends JpaRepository<PaymentRequestEvent, UUID> {

    List<PaymentRequestEvent> findByRequestIdOrderByCreatedAtAsc(UUID requestId);
}
