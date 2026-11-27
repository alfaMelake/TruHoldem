package com.truholdem.dto;

import com.truholdem.model.HandHistory;
import com.truholdem.model.HandHistory.ActionRecord;
import com.truholdem.model.HandHistory.CardRecord;
import com.truholdem.model.HandHistory.HandHistoryPlayer;
import com.truholdem.model.HandViewer;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * A played hand as one person may see it: their own cards, and those the table was shown.
 *
 * <p>The hand itself keeps everybody's, folded ones included. Sent as it is, anybody could
 * read what their opponents had been playing.
 */
public record HandHistoryDto(
        UUID id,
        UUID gameId,
        int handNumber,
        Instant playedAt,
        int smallBlind,
        int bigBlind,
        int dealerPosition,
        String winnerName,
        String winningHandDescription,
        int finalPot,
        List<Seat> players,
        List<ActionRecord> actions,
        List<CardRecord> board,
        /**
         * How the hand was settled, in words: chips given back because nobody matched them,
         * then each pot with who could win it and who was paid what. Amounts and names only.
         */
        String settlement) {

    public record Seat(
            UUID playerId,
            String playerName,
            int startingChips,
            int seatPosition,
            String holeCard1Suit,
            String holeCard1Value,
            String holeCard2Suit,
            String holeCard2Value,
            boolean mine,
            int chipsBet,
            int chipsWon) {

        static Seat of(HandHistoryPlayer seat, HandViewer viewer) {
            boolean mine = viewer.played(seat);
            boolean visible = mine || seat.isShown();
            return new Seat(
                    seat.getPlayerId(),
                    seat.getPlayerName(),
                    seat.getStartingChips(),
                    seat.getSeatPosition(),
                    visible ? seat.getHoleCard1Suit() : null,
                    visible ? seat.getHoleCard1Value() : null,
                    visible ? seat.getHoleCard2Suit() : null,
                    visible ? seat.getHoleCard2Value() : null,
                    mine,
                    seat.getChipsBet(),
                    seat.getChipsWon());
        }
    }

    public static HandHistoryDto of(HandHistory hand, HandViewer viewer) {
        return new HandHistoryDto(
                hand.getId(),
                hand.getGameId(),
                hand.getHandNumber(),
                when(hand),
                hand.getSmallBlind(),
                hand.getBigBlind(),
                hand.getDealerPosition(),
                hand.getWinnerName(),
                hand.getWinningHandDescription(),
                hand.getFinalPot(),
                seats(hand).stream().map(seat -> Seat.of(seat, viewer)).toList(),
                List.copyOf(hand.getActions()),
                List.copyOf(hand.getBoard()),
                hand.getSettlement());
    }

    /** The seats in the order the table has them, which is what the button's place counts in. */
    public static List<HandHistoryPlayer> seats(HandHistory hand) {
        return hand.getPlayers().stream()
                .sorted(Comparator.comparingInt(HandHistoryPlayer::getSeatPosition))
                .toList();
    }

    /** The moment itself: the hand keeps the server's clock without its time zone. */
    static Instant when(HandHistory hand) {
        return hand.getPlayedAt() == null ? null : hand.getPlayedAt().atZone(ZoneId.systemDefault()).toInstant();
    }
}
