package com.truholdem.dto;

import com.truholdem.model.GameUpdateType;

/**
 * DTO representing a game update message for WebSocket broadcasts.
 * Uses GameUpdateType enum for type-safe update categorization.
 *
 * <p>Carries a {@link GameViewDto}, not the {@code Game} entity: every subscriber to a
 * table topic receives the same bytes, so a message sent to {@code /topic/game/{id}}
 * must not contain anybody's hole cards.
 *
 * <p>The same record also carries the private per-player view delivered to
 * {@code /user/queue/game/{id}}, which does include that one player's own cards. What
 * makes a payload safe is the destination it is addressed to, so build these through
 * {@link com.truholdem.service.GameNotificationService} rather than by hand.
 *
 * <p>A broadcast on the shared feed is numbered: {@code sequenceNumber} goes up by one
 * with each, within the run named by {@code sequenceEpoch} (see
 * {@link com.truholdem.websocket.TableSequencer}). Private views and replies are not,
 * and leave both null.
 */
public record WebSocketGameUpdateMessage(
    GameUpdateType type,
    GameViewDto game,
    Object payload,
    String message,
    Long sequenceNumber,
    String sequenceEpoch
) {

    /** An unnumbered message: a private view, a reply, an error. */
    public WebSocketGameUpdateMessage(GameUpdateType type, GameViewDto game, Object payload, String message) {
        this(type, game, payload, message, null, null);
    }

    /** This message, numbered for the shared feed. */
    public WebSocketGameUpdateMessage numbered(long sequence, String epoch) {
        return new WebSocketGameUpdateMessage(type, game, payload, message, sequence, epoch);
    }
}
