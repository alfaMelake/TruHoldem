package com.truholdem.dto;

import com.truholdem.model.GameUpdateType;

/**
 * DTO representing a game update message for WebSocket broadcasts.
 * Uses GameUpdateType enum for type-safe update categorization.
 *
 * <p>Carries a {@link GameViewDto}, not the {@code Game} entity: every subscriber to a
 * table topic receives the same bytes, so the payload must not contain anybody's hole
 * cards. Clients keep their own hand from the REST response and merge it over updates.
 */
public record WebSocketGameUpdateMessage(
    GameUpdateType type,
    GameViewDto game,
    Object payload,
    String message
) {}
