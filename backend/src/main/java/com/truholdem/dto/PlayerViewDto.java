package com.truholdem.dto;

import com.truholdem.model.Card;

import java.util.List;
import java.util.UUID;

/**
 * A seat as one particular viewer is allowed to see it.
 *
 * <p>The entity this is built from carries every player's hole cards, so serialising
 * {@code Player} straight to the client handed anyone with devtools the whole table's
 * hands. {@link #hand} here is empty unless the viewer is entitled to those two cards,
 * and {@link #cardCount} exists so the client can still draw the right number of
 * face-down backs for a hand it cannot see.
 *
 * <p>Record component names are the JSON keys, so {@code folded}, {@code isBot} and
 * {@code isAllIn} deliberately keep the names the entity exposed via {@code @JsonProperty}.
 */
public record PlayerViewDto(
        UUID id,
        String name,
        List<Card> hand,
        int cardCount,
        boolean revealed,
        int chips,
        int betAmount,
        int totalBetInRound,
        boolean folded,
        boolean sittingOut,
        boolean isBot,
        boolean isAllIn,
        boolean hasActed,
        int seatPosition) {
}
