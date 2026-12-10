package com.truholdem.dto;

import com.truholdem.model.Card;
import com.truholdem.model.Game;
import com.truholdem.model.GamePhase;
import com.truholdem.model.Player;
import com.truholdem.model.PotShare;
import com.truholdem.model.Pots;
import com.truholdem.model.RunItChoice;
import com.truholdem.model.TableStatus;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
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
        boolean runningOut,
        /**
         * The seat on the clock is deciding whether to straddle, not how to bet. Nobody is
         * sent their own cards meanwhile: straddles are blind.
         */
        boolean straddleOpen,
        /** What the seat deciding would straddle to, as its whole bet; 0 when nobody is. */
        int straddleAmount,
        /** How long a seat has to decide whether to straddle, in seconds. */
        int straddleSeconds,
        /**
         * Moves on whenever the decision in front of the table changes. Sent back with an
         * action, it lets the server refuse an action chosen against an earlier state.
         */
        int actionSequence,
        /** The smallest total a raise (or a bet, on a new street) can be made to. */
        int minRaiseTo,
        /**
         * The main pot and each side pot: as they stand during a hand, and as they were paid
         * once it is settled.
         */
        List<PotViewDto> pots,
        /**
         * The seat the button is on. At a tournament table it can be an empty seat (a dead
         * button), in which case {@code deadButton} is true and {@code dealerPosition} is the
         * player dealt to as the dealer.
         */
        int buttonSeat,
        boolean deadButton,
        /**
         * The players all in are choosing to run the board once or twice. Nobody's cards are
         * turned over meanwhile; each seat's {@code runItChoice} says who has answered.
         */
        boolean runItDeciding,
        /** Seconds left to choose, while {@code runItDeciding}; null otherwise. */
        Double runItSecondsRemaining,
        /** How long the players have to choose, in seconds. */
        int runItSeconds,
        /** How many times the hand's board is run: 1, or 2 once every player all in agreed. */
        int runCount,
        /** Run twice: how many board cards both runs share (out before the runs began). */
        int runItSharedCards,
        /**
         * Run twice: the second run's board, shared cards first, as far as it has been dealt;
         * empty when the board is run once. {@code communityCards} is the first run's.
         */
        List<Card> secondBoard,
        /** PLAY (free chips) or REAL (every chip is a birr from the player's wallet). */
        String moneyMode,
        /** The mode the table changes to once its players have left; null when none is waiting. */
        String pendingMoneyMode,
        /** The poker game dealt here: NLHE. */
        String gameType,
        /** The buy-in range, in chips: also the range of a refill, and the most a top-up reaches. */
        int minBuyIn,
        int maxBuyIn,
        /** Whether a new player may sit down: open, in service, not waiting to change mode. */
        boolean takingNewPlayers) {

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

        // Only the winners of a pot cards decided are turned face up: a seat that took a pot
        // nobody else could win showed nothing to take it.
        java.util.Set<UUID> showdownWinners = game.getShowdownWinnerIds();
        List<PlayerViewDto> players = game.getPlayers().stream()
                .map(p -> toView(p, viewerUserId, ownership, revealWinners, game.isCardsExposed(),
                        showdownWinners, game.isStraddleOpen(), game.mayRaise(p), game.isRunItDecisionOpen()))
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
                game.getRunoutNextAt() != null,
                game.isStraddleOpen(),
                game.isStraddleOpen() ? game.straddleAmount() : 0,
                Game.STRADDLE_SECONDS,
                game.getActionSequence(),
                game.minRaiseTo(),
                pots(game),
                game.getButtonSeatPosition(),
                game.isDeadButton(),
                game.isRunItDecisionOpen(),
                runItSecondsRemaining(game),
                Game.RUN_IT_SECONDS,
                game.getRunCount(),
                game.getRunItSharedCards(),
                List.copyOf(game.getSecondBoard()),
                game.getMoneyMode().name(),
                game.getPendingMoneyMode() == null ? null : game.getPendingMoneyMode().name(),
                game.getGameType().name(),
                game.getMinBuyIn(),
                game.getMaxBuyIn(),
                game.isTakingNewPlayers());
    }

    /** Seconds left to choose to run it once or twice, or null when nobody is choosing. */
    private static Double runItSecondsRemaining(Game game) {
        Instant deadline = game.getRunItDeadline();
        if (deadline == null) {
            return null;
        }
        return Math.max(0, Duration.between(Instant.now(), deadline).toMillis()) / 1000.0;
    }

    /**
     * What the viewer may know of a seat's answer to running it once or twice. While the
     * choice is open it is made blind: the owner sees their own answer, everybody else only
     * whether the seat has answered (DECIDED) or not (PENDING). Once it is made, every answer
     * is public. Null for a seat that was never asked.
     */
    private static String runItChoice(Player player, boolean isOwnSeat, boolean deciding) {
        RunItChoice choice = player.getRunItChoice();
        if (deciding) {
            if (player.isFolded()) {
                return null;
            }
            if (choice == null) {
                return "PENDING";
            }
            return isOwnSeat ? choice.name() : "DECIDED";
        }
        return choice == null ? null : choice.name();
    }

    /**
     * The pots for the table to show. A settled hand: each pot as it was paid, from the
     * settlement's own record. A hand in progress: the pots as they stand ({@link Pots#live}),
     * the same arithmetic the settlement will use. No hand: none.
     */
    private static List<PotViewDto> pots(Game game) {
        if (game.isFinished() && !game.getPotShares().isEmpty()) {
            Map<Integer, List<PotShare>> byPot = new TreeMap<>();
            for (PotShare share : game.getPotShares()) {
                byPot.computeIfAbsent(share.getPotIndex(), i -> new ArrayList<>()).add(share);
            }
            List<PotViewDto> pots = new ArrayList<>();
            for (List<PotShare> shares : byPot.values()) {
                pots.add(new PotViewDto(
                        shares.get(0).getPotAmount(),
                        shares.stream().map(PotShare::getPlayerId).toList(),
                        shares.stream().filter(s -> s.getWon() > 0)
                                .map(s -> new PotViewDto.Winner(s.getPlayerId(), s.getWon())).toList()));
            }
            return pots;
        }
        if (game.getTableStatus() == TableStatus.RUNNING && !game.isFinished()) {
            return Pots.live(game).stream()
                    .map(pot -> new PotViewDto(pot.amount(), pot.eligible(), List.of()))
                    .toList();
        }
        return List.of();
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
            java.util.Collection<UUID> winnerIds,
            boolean straddleOpen,
            boolean canRaise,
            boolean runItDeciding) {

        boolean isOwnSeat = owns(player, viewerUserId, ownership);

        // A folded player never shows, even if they are listed as a winner of a side pot
        // they were not contesting.
        // An all-in runout turns every hand still in it face up.
        boolean revealed = !player.isFolded()
                && ((revealWinners && winnerIds.contains(player.getId())) || cardsExposed);

        List<Card> hand = player.getHand() == null ? List.of() : player.getHand();
        int cardCount = hand.size();
        int allCards = (1 << cardCount) - 1;
        // Which cards the table can see: all of a hand turned over, otherwise those the
        // player chose to show. A player's own seat is told only what they chose -- they hold
        // the whole hand anyway, and `revealed` says when the table sees all of it -- so their
        // screen marks the cards they are showing, and not every card a showdown or an
        // all-in runout turned over.
        int chosen = player.getShownCards() & allCards;
        int shownCards = revealed && !isOwnSeat ? allCards : chosen;

        // What leaves the server: the whole hand for its owner or a reveal, otherwise only
        // the cards the player chose to show, in order.
        List<Card> visibleHand;
        if (straddleOpen) {
            // Straddles are decided blind: not even the owner sees these yet.
            visibleHand = List.of();
            shownCards = 0;
        } else if (isOwnSeat || revealed) {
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
                player.getAvatarUrl(),
                canRaise,
                player.isWaitingForBigBlind(),
                player.isPostBlindNow(),
                player.isMissedSmallBlind(),
                player.isMissedBigBlind(),
                player.getTimeBankSeconds(),
                player.isUsingTimeBank(),
                runItChoice(player, isOwnSeat, runItDeciding));
    }
}
