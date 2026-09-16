package com.truholdem.dto;

import com.truholdem.model.Card;
import com.truholdem.model.Game;
import com.truholdem.model.GamePhase;
import com.truholdem.model.Player;
import com.truholdem.model.TableStatus;

import java.util.List;
import java.util.UUID;

/**
 * The game state as one particular viewer is allowed to see it.
 *
 * <p>Returning the {@code Game} entity itself leaked two things the client has no business
 * holding: every opponent's hole cards, and {@code Game.deck} — the entire undealt
 * remainder, which gives away every future board card. Neither appears here.
 *
 * <p>The three factories below are the whole visibility policy, kept in one place:
 * <ul>
 *   <li>{@link #forViewer} — an authenticated caller; they see the seats they own.</li>
 *   <li>{@link #forGuest} — the legacy single-player API, where the one non-bot seat
 *       belongs to whoever is holding the browser.</li>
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
        List<UUID> winnerIds,
        boolean isFinished,
        int handNumber,
        int lastRaiseAmount,
        int minRaiseAmount) {

    /** How the viewer's own seats are identified when building a view. */
    private enum Ownership {
        /** Seats whose {@code userId} matches the viewer. */
        BY_USER_ID,
        /** Any non-bot seat — correct only for the single-human legacy API. */
        ANY_HUMAN,
        /** No seat is the viewer's; used for payloads with many recipients. */
        NONE
    }

    /** View for an authenticated caller: their own seats plus any showdown reveal. */
    public static GameViewDto forViewer(Game game, UUID viewerUserId) {
        return of(game, viewerUserId, viewerUserId == null ? Ownership.NONE : Ownership.BY_USER_ID);
    }

    /**
     * View for the legacy single-player API, which has no per-user seats: the sole
     * non-bot seat is the caller's.
     */
    public static GameViewDto forGuest(Game game) {
        return of(game, null, Ownership.ANY_HUMAN);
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
                .map(p -> toView(p, viewerUserId, ownership, revealWinners, game.getWinnerIds()))
                .toList();

        // Which seat belongs to the caller. The client used to work this out by taking the
        // first non-bot seat, which is right for one human at a table and wrong the moment
        // a second real player sits down -- both browsers would drive the same seat.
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
                List.copyOf(game.getWinnerIds()),
                game.isFinished(),
                game.getHandNumber(),
                game.getLastRaiseAmount(),
                game.getMinRaiseAmount());
    }

    /** Whether this seat belongs to the viewer, under the given ownership rule. */
    private static boolean owns(Player player, UUID viewerUserId, Ownership ownership) {
        return switch (ownership) {
            case BY_USER_ID -> player.isOwnedBy(viewerUserId);
            case ANY_HUMAN -> !player.isBot();
            case NONE -> false;
        };
    }

    private static PlayerViewDto toView(
            Player player,
            UUID viewerUserId,
            Ownership ownership,
            boolean revealWinners,
            List<UUID> winnerIds) {

        boolean isOwnSeat = owns(player, viewerUserId, ownership);

        // A folded player never shows, even if they are listed as a winner of a side pot
        // they were not contesting.
        boolean revealed = revealWinners && !player.isFolded() && winnerIds.contains(player.getId());
        boolean visible = isOwnSeat || revealed;

        int cardCount = player.getHand() == null ? 0 : player.getHand().size();

        return new PlayerViewDto(
                player.getId(),
                player.getName(),
                visible ? List.copyOf(player.getHand()) : List.of(),
                cardCount,
                revealed,
                player.getChips(),
                player.getBetAmount(),
                player.getTotalBetInRound(),
                player.isFolded(),
                player.isSittingOut(),
                player.isBot(),
                player.isAllIn(),
                player.hasActed(),
                player.getSeatPosition());
    }
}
