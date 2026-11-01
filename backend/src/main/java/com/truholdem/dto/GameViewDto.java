package com.truholdem.dto;

import com.truholdem.model.Card;
import com.truholdem.model.Game;
import com.truholdem.model.GamePhase;
import com.truholdem.model.Player;
import com.truholdem.model.TableStatus;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The game state as one particular viewer is allowed to see it.
 *
 * <p>Returning the {@code Game} entity itself leaked two things the client has no business
 * holding: every opponent's hole cards, and {@code Game.deck} — the entire undealt
 * remainder, which gives away every future board card. Neither appears here.
 *
 * <p>The two factories below are the whole visibility policy, kept in one place:
 * <ul>
 *   <li>{@link #forViewer} — an authenticated caller; they see the seats they own.</li>
 *   <li>{@link #forBroadcast} — a shared WebSocket topic with many recipients, so no
 *       private hand may be included at all.</li>
 * </ul>
 *
 * <p>All three additionally reveal a showdown winner's hand, which is public information
 * once a hand is contested to the end.
 */
public record GameViewDto(
        UUID id,
        String name,
        int maxSeats,
        TableStatus tableStatus,
        int openSeats,
        boolean joinable,
        List<PlayerViewDto> players,
        UUID viewerPlayerId,
        List<Card> communityCards,
        int currentPot,
        GamePhase phase,
        int currentPlayerIndex,
        int currentBet,
        int smallBlind,
        int bigBlind,
        int dealerPosition,
        String winnerName,
        String winningHandDescription,
        int winningAmount,
        List<UUID> winnerIds,
        boolean isFinished,
        int handNumber,
        int lastRaiseAmount,
        int minRaiseAmount,
        int turnSeconds,
        Double turnSecondsRemaining,
        /** The tournament this table belongs to, or null at a cash table. */
        UUID tournamentId,
        /** The big blind ante for this hand; zero when there is none. */
        int ante,
        /**
         * The board that would have come, for a hand won without a showdown before the
         * river; empty otherwise.
         */
        List<Card> rabbitCards,
        /** The hands are face up and the board is being dealt with no more betting. */
        boolean runningOut) {

    /** How the viewer's own seats are identified when building a view. */
    private enum Ownership {
        /** Seats whose {@code userId} matches the viewer. */
        BY_USER_ID,
        /** No seat is the viewer's; used for payloads with many recipients. */
        NONE
    }

    /** View for an authenticated caller: their own seats plus any showdown reveal. */
    public static GameViewDto forViewer(Game game, UUID viewerUserId) {
        return of(game, viewerUserId, viewerUserId == null ? Ownership.NONE : Ownership.BY_USER_ID);
    }

    /**
     * View for a shared WebSocket topic. Every recipient gets the same bytes, so no
     * seat counts as "yours" and only showdown reveals carry cards.
     */
    public static GameViewDto forBroadcast(Game game) {
        return of(game, null, Ownership.NONE);
    }

    private static GameViewDto of(Game game, UUID viewerUserId, Ownership ownership) {
        if (game == null) {
            return null;
        }

        // A hand only becomes public if it was actually contested to the end. When
        // everyone folds to the winner they take the pot without showing, exactly as
        // at a real table.
        boolean showdownOver = game.isFinished()
                || game.getPhase() == GamePhase.SHOWDOWN
                || game.getPhase() == GamePhase.FINISHED;
        boolean contested = game.getPlayers().stream().filter(p -> !p.isFolded()).count() >= 2;
        boolean revealWinners = showdownOver && contested;

        List<PlayerViewDto> players = game.getPlayers().stream()
                .map(p -> toView(p, viewerUserId, ownership, revealWinners, game.isCardsExposed(),
                        game.getWinnerIds()))
                .toList();

        // Which seat belongs to the caller. The server decides this from seat ownership
        // rather than letting the client guess: two browsers at the same table must never
        // resolve to the same seat.
        UUID viewerPlayerId = game.getPlayers().stream()
                .filter(p -> owns(p, viewerUserId, ownership))
                .map(Player::getId)
                .findFirst()
                .orElse(null);

        return new GameViewDto(
                game.getId(),
                game.getName(),
                game.getMaxSeats(),
                game.getTableStatus(),
                game.getOpenSeats(),
                game.isJoinable(),
                players,
                viewerPlayerId,
                List.copyOf(game.getCommunityCards()),
                game.getCurrentPot(),
                game.getPhase(),
                game.getCurrentPlayerIndex(),
                game.getCurrentBet(),
                game.getSmallBlind(),
                game.getBigBlind(),
                game.getDealerPosition(),
                game.getWinnerName(),
                game.getWinningHandDescription(),
                game.getWinningAmount(),
                List.copyOf(game.getWinnerIds()),
                game.isFinished(),
                game.getHandNumber(),
                game.getLastRaiseAmount(),
                game.getMinRaiseAmount(),
                game.getTurnSeconds(),
                turnSecondsRemaining(game),
                game.getTournamentId(),
                game.getAnte(),
                game.getRabbitCards(),
                game.getRunoutNextAt() != null);
    }

    /**
     * How long the seat on the clock has left, or null when nobody is being asked to act.
     *
     * <p>Sent as a remaining duration rather than as the deadline itself, because a
     * deadline has to be read against a clock and the client's clock is not the server's.
     * A phone several seconds out of step with a laptop would draw a visibly different
     * bar from the same timestamp; both can count down from the same number of seconds.
     *
     * <p>Computed as the payload is built, so it is current at the moment it is sent
     * rather than at the moment the turn started.
     */
    private static Double turnSecondsRemaining(Game game) {
        Instant endsAt = game.getTurnEndsAt();
        if (endsAt == null) {
            return null;
        }

        long remainingMillis = Duration.between(Instant.now(), endsAt).toMillis();
        return Math.max(0, remainingMillis) / 1000.0;
    }

    /** Whether this seat belongs to the viewer, under the given ownership rule. */
    private static boolean owns(Player player, UUID viewerUserId, Ownership ownership) {
        return switch (ownership) {
            case BY_USER_ID -> player.isOwnedBy(viewerUserId);
            case NONE -> false;
        };
    }

    private static PlayerViewDto toView(
            Player player,
            UUID viewerUserId,
            Ownership ownership,
            boolean revealWinners,
            boolean cardsExposed,
            List<UUID> winnerIds) {

        boolean isOwnSeat = owns(player, viewerUserId, ownership);

        // A folded player never shows, even if they are listed as a winner of a side pot
        // they were not contesting.
        // An all-in runout turns every hand still in it face up.
        boolean revealed = !player.isFolded()
                && ((revealWinners && winnerIds.contains(player.getId())) || cardsExposed);

        List<Card> hand = player.getHand() == null ? List.of() : player.getHand();
        int cardCount = hand.size();
        int allCards = (1 << cardCount) - 1;
        int shownCards = revealed ? allCards : player.getShownCards() & allCards;

        // What leaves the server: the whole hand for its owner or a reveal, otherwise only
        // the cards the player chose to show, in order.
        List<Card> visibleHand;
        if (isOwnSeat || revealed) {
            visibleHand = List.copyOf(hand);
        } else {
            visibleHand = new java.util.ArrayList<>();
            for (int i = 0; i < cardCount; i++) {
                if ((shownCards & (1 << i)) != 0) {
                    visibleHand.add(hand.get(i));
                }
            }
            visibleHand = List.copyOf(visibleHand);
        }

        Double refillSecondsRemaining = player.getRefillDeadline() == null
                ? null
                : Math.max(0, Duration.between(Instant.now(), player.getRefillDeadline()).toMillis()) / 1000.0;

        return new PlayerViewDto(
                player.getId(),
                player.getName(),
                visibleHand,
                cardCount,
                revealed,
                player.getChips(),
                player.getBetAmount(),
                player.getTotalBetInRound(),
                player.isFolded(),
                player.isSittingOut(),
                player.isLeaving(),
                player.isAllIn(),
                player.hasActed(),
                player.getSeatPosition(),
                shownCards,
                player.isAway(),
                refillSecondsRemaining,
                player.getPendingTopUp(),
                player.getAvatarUrl());
    }
}
