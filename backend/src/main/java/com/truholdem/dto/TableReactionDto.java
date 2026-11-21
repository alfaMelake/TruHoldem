package com.truholdem.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * An emote a player shows on their own seat, or something they throw at another seat. Not
 * stored: it is played once, on every screen watching the table, and forgotten.
 */
public record TableReactionDto(
        UUID id,
        UUID tableId,
        /** {@code EMOTE} or {@code THROW}. */
        String kind,
        /** Which emote or throwable, by name: {@code laugh}, {@code poop}, ... */
        String item,
        UUID fromPlayerId,
        String fromName,
        /** The seat a throwable is aimed at; null for an emote. */
        UUID targetPlayerId,
        /** Echoed to the sender, which has already played its own and skips the echo. */
        String clientId,
        Instant sentAt) {
}
