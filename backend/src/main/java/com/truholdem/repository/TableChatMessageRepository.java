package com.truholdem.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.truholdem.model.TableChatMessage;

@Repository
public interface TableChatMessageRepository extends JpaRepository<TableChatMessage, UUID> {

    /** The newest messages of a table's chat, newest first. */
    List<TableChatMessage> findByTableIdOrderByCreatedAtDesc(UUID tableId, Pageable page);

    /** The messages before a point in a table's chat, newest first: older history. */
    List<TableChatMessage> findByTableIdAndCreatedAtBeforeOrderByCreatedAtDesc(
            UUID tableId, Instant before, Pageable page);

    /** A message already stored for this send, when it is being retried. */
    Optional<TableChatMessage> findByTableIdAndSenderUserIdAndClientId(
            UUID tableId, UUID senderUserId, String clientId);
}
