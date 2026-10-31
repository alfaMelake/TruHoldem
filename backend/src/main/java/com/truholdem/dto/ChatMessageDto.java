package com.truholdem.dto;

import java.time.Instant;
import java.util.UUID;

import com.truholdem.model.TableChatMessage;

/**
 * A chat message as clients see it. Senders are identified by their seat, as everywhere
 * else at the table; the account behind the seat is not part of it.
 */
public record ChatMessageDto(
        UUID id,
        UUID tableId,
        UUID senderPlayerId,
        String senderName,
        String content,
        /** Echoed to the sender so it can match the stored message to the one it sent. */
        String clientId,
        Instant sentAt) {

    public static ChatMessageDto from(TableChatMessage message) {
        return new ChatMessageDto(
                message.getId(),
                message.getTableId(),
                message.getSenderPlayerId(),
                message.getSenderName(),
                message.getContent(),
                message.getClientId(),
                message.getCreatedAt());
    }
}
