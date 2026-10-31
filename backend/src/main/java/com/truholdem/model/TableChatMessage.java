package com.truholdem.model;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/**
 * One message in a table's chat. A table is its own room: every message belongs to
 * exactly one table and is only ever delivered to the players seated there.
 */
@Entity
@Table(name = "table_chat_messages", indexes = {
        @Index(name = "idx_table_chat_table_created", columnList = "table_id, created_at")
})
public class TableChatMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "table_id", nullable = false)
    private UUID tableId;

    /** The account that sent it. Kept for moderation; never sent to clients. */
    @Column(name = "sender_user_id", nullable = false)
    private UUID senderUserId;

    /** The sender's seat, which is how the table's clients know them. */
    @Column(name = "sender_player_id", nullable = false)
    private UUID senderPlayerId;

    @Column(name = "sender_name", nullable = false, length = 100)
    private String senderName;

    @Column(name = "content", nullable = false, length = 300)
    private String content;

    /** The sender's own id for the message, so a retried send is stored once. */
    @Column(name = "client_id", length = 64)
    private String clientId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected TableChatMessage() {
    }

    public TableChatMessage(UUID tableId, UUID senderUserId, UUID senderPlayerId, String senderName,
                            String content, String clientId) {
        this.tableId = tableId;
        this.senderUserId = senderUserId;
        this.senderPlayerId = senderPlayerId;
        this.senderName = senderName;
        this.content = content;
        this.clientId = clientId;
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getTableId() {
        return tableId;
    }

    public UUID getSenderUserId() {
        return senderUserId;
    }

    public UUID getSenderPlayerId() {
        return senderPlayerId;
    }

    public String getSenderName() {
        return senderName;
    }

    public String getContent() {
        return content;
    }

    public String getClientId() {
        return clientId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
