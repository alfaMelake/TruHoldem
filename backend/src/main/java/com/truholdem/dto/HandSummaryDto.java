package com.truholdem.dto;

import com.truholdem.model.HandHistory;
import com.truholdem.model.HandHistory.HandHistoryPlayer;
import com.truholdem.model.HandViewer;

import java.time.Instant;
import java.util.UUID;

/** One line of a player's own history: a hand they were dealt, and how it came out for them. */
public record HandSummaryDto(
        UUID id,
        UUID gameId,
        int handNumber,
        Instant playedAt,
        int smallBlind,
        int bigBlind,
        String winnerName,
        String winningHandDescription,
        int finalPot,
        /** Whether the player took any of the pot. */
        boolean won,
        /** What the player came out ahead by, or behind; null for a hand from before that was kept. */
        Integer net) {

    public static HandSummaryDto of(HandHistory hand, HandViewer viewer) {
        HandHistoryPlayer seat = hand.getPlayers().stream().filter(viewer::played).findFirst().orElseThrow();
        boolean kept = seat.getUserId() != null;
        return new HandSummaryDto(
                hand.getId(),
                hand.getGameId(),
                hand.getHandNumber(),
                HandHistoryDto.when(hand),
                hand.getSmallBlind(),
                hand.getBigBlind(),
                hand.getWinnerName(),
                hand.getWinningHandDescription(),
                hand.getFinalPot(),
                kept ? seat.getChipsWon() > 0 : seat.getPlayerName().equals(hand.getWinnerName()),
                kept ? seat.getChipsWon() - seat.getChipsBet() : null);
    }
}
