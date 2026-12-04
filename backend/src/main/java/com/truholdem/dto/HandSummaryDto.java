package com.truholdem.dto;

import com.truholdem.model.HandHistory;
import com.truholdem.model.HandHistory.HandHistoryPlayer;
import com.truholdem.model.HandViewer;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** One line of a player's own history: a hand they were dealt, and how it came out for them. */
public record HandSummaryDto(
        UUID id,
        UUID gameId,
        int handNumber,
        Instant playedAt,
        int smallBlind,
        int bigBlind,
        /** The player who won the most; {@link #winners} has every one. */
        String winnerName,
        String winningHandDescription,
        int finalPot,
        /** Whether the player took any of the pot. */
        boolean won,
        /** What the player came out ahead by, or behind; null for a hand from before that was kept. */
        Integer net,
        /**
         * Everybody who took chips from the pot, the most first. More than one when the pot was
         * split -- between tied hands, side pots, or the two runs of a board run twice.
         */
        List<Winner> winners,
        /** How many boards the pots were played on: 1, or 2 when the board was run twice. */
        int runoutCount) {

    /** A player who took chips from the pot, and how many in all. */
    public record Winner(String playerName, int amount) {
    }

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
                kept ? seat.getChipsWon() - seat.getChipsBet() : null,
                winners(hand),
                hand.getRunoutCount());
    }

    /**
     * Every seat that took chips, the most first; for a hand from before what each seat won was
     * kept, the one winner it named.
     */
    public static List<Winner> winners(HandHistory hand) {
        List<Winner> winners = hand.getPlayers().stream()
                .filter(p -> p.getChipsWon() > 0)
                .sorted(Comparator.comparingInt(HandHistoryPlayer::getChipsWon).reversed())
                .map(p -> new Winner(p.getPlayerName(), p.getChipsWon()))
                .toList();
        if (winners.isEmpty() && hand.getWinnerName() != null) {
            return List.of(new Winner(hand.getWinnerName(), hand.getFinalPot()));
        }
        return winners;
    }
}
