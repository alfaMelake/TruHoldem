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
 * <p>Record component names are the JSON keys, so {@code folded} and {@code isAllIn}
 * deliberately keep the names the entity exposed via {@code @JsonProperty}.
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
        boolean leaving,
        boolean isAllIn,
        boolean hasActed,
        int seatPosition,
        /**
         * Which of {@link #hand}'s positions the table can see, as bits (bit 0 the first
         * card). 3 when the whole hand is public; for a player who chose to show one card,
         * {@code hand} holds just that card and this says where it goes.
         */
        int shownCards,
        /** Sitting out by choice: not dealt in until they come back. */
        boolean away,
        /**
         * Away mode: seconds left to come back (or, for an empty stack, refill) before the
         * seat is given up; null when the seat is not away.
         */
        Double refillSecondsRemaining,
        /** Chips added during a hand, joining the stack when it ends. */
        int pendingTopUp,
        /** The owner's picture, or null. */
        String avatarUrl,
        /**
         * Whether this seat may bet or raise now, rather than only call or fold: decided by the
         * server ({@code Game.mayRaise}), so a seat that has already acted and faces only a
         * short all-in is never offered a raise.
         */
        boolean canRaise,
        /** Cash tables: not dealt in until the big blind reaches this seat, or it posts. */
        boolean waitingForBigBlind,
        /** The waiting seat has chosen to post and be dealt into the next hand. */
        boolean postBlindNow,
        /** Blinds this seat missed while sitting out: owed (dead small, live big) to post now. */
        boolean missedSmallBlind,
        boolean missedBigBlind,
        /** Tournament seats: seconds of time bank left. */
        int timeBankSeconds,
        /** The seat on the clock is drawing on its time bank. */
        boolean usingTimeBank,
        /**
         * Running it once or twice: ONCE or TWICE; while the choice is open, PENDING for a seat
         * that has not answered and DECIDED for another viewer's seat that has (the choice is
         * made blind). Null when the seat was not asked.
         */
        String runItChoice) {
}
