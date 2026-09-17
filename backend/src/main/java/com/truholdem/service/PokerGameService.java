package com.truholdem.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.truholdem.dto.ShowdownResult;
import com.truholdem.dto.ShowdownResult.WinnerInfo;
import com.truholdem.model.Card;
import com.truholdem.model.Deck;
import com.truholdem.model.Game;
import com.truholdem.model.HandRanking;
import com.truholdem.model.GamePhase;
import com.truholdem.model.Player;
import com.truholdem.model.PlayerAction;
import com.truholdem.model.TableStatus;
import com.truholdem.repository.GameRepository;

@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
public class PokerGameService {

    private static final Logger logger = LoggerFactory.getLogger(PokerGameService.class);

    /** Heads-up is the smallest real table; 10 is the largest a Hold'em table seats. */
    private static final int MIN_SEATS_PER_TABLE = 2;
    private static final int MAX_SEATS_PER_TABLE = 10;

    private final GameRepository gameRepository;
    private final HandEvaluator handEvaluator;
    private final HandHistoryService handHistoryService;
    private final PlayerStatisticsService playerStatisticsService;
    private final GameNotificationService notificationService;
    private final GameMetricsService metricsService;
    private final TablePresenceService presenceService;

    /** How long a seat has to act. The same figure the table clock enforces. */
    private final int turnSeconds;

    public PokerGameService(
            GameRepository gameRepository,
            HandEvaluator handEvaluator,
            HandHistoryService handHistoryService,
            PlayerStatisticsService playerStatisticsService,
            GameNotificationService notificationService,
            GameMetricsService metricsService,
            TablePresenceService presenceService,
            @Value("${app.table.turn-seconds:30}") int turnSeconds) {
        this.gameRepository = gameRepository;
        this.handEvaluator = handEvaluator;
        this.handHistoryService = handHistoryService;
        this.playerStatisticsService = playerStatisticsService;
        this.notificationService = notificationService;
        this.metricsService = metricsService;
        this.presenceService = presenceService;
        this.turnSeconds = turnSeconds;
    }

    @CacheEvict(value = "games", key = "#gameId")
    public Game playerAct(UUID gameId, UUID playerId, PlayerAction action, int amount) {
        return metricsService.timeActionProcessing(() -> {
            Game game = findGameById(gameId);
            Player player = findPlayerInGame(game, playerId);

            validatePlayerTurn(game, playerId);
            validatePlayerCanAct(player);

            logger.debug("Player {} performing action {} with amount {}", player.getName(), action, amount);

            metricsService.recordPlayerAction(action.name());

            int actualAmount = 0;
            switch (action) {
                case FOLD -> {
                    handleFold(game, player);
                    metricsService.incrementFolds();
                }
                case CHECK -> handleCheck(game, player);
                case CALL -> actualAmount = handleCall(game, player);
                case BET -> actualAmount = handleBet(game, player, amount);
                case RAISE -> actualAmount = handleRaise(game, player, amount);
                case ALL_IN -> actualAmount = handleAllIn(game, player);
            }

            player.setHasActed(true);

            handHistoryService.recordAction(gameId, player, action, actualAmount, game.getPhase());
            playerStatisticsService.recordAction(player.getName(), action.name());

            if (player.isAllIn()) {
                playerStatisticsService.recordAllIn(player.getName());
            }

            advanceGame(game);

            // Broadcast after the turn has moved, not before. Announcing the action first
            // sends every other client a state whose currentPlayerIndex still points at
            // the player who just acted -- their tables sat on "waiting for" the folder
            // and the next player was never given their buttons. The acting client hid
            // this from itself by re-reading over REST; nobody else got a second chance.
            notificationService.broadcastPlayerAction(game, player, action.name(), actualAmount);

            Player nextPlayer = game.getCurrentPlayer();
            logger.info("After {} by {}: next to act is {} (index {})",
                action, player.getName(),
                nextPlayer != null ? nextPlayer.getName() : "null",
                game.getCurrentPlayerIndex());

            return gameRepository.save(game);
        });
    }

    @Cacheable(value = "games", key = "#gameId", unless = "#result == null")
    @Transactional(readOnly = true)
    public Optional<Game> getGame(UUID gameId) {
        return gameRepository.findById(gameId);
    }

    @CacheEvict(value = "games", key = "#gameId")
    public Game startNewHand(UUID gameId) {
        Game game = findGameById(gameId);

        game.getPlayers().removeIf(p -> p.getChips() <= 0);

        if (game.getPlayers().size() < 2) {
            throw new IllegalStateException("Not enough players with chips to continue");
        }

        game.resetForNewHand();

        Deck deck = new Deck();
        deck.shuffle();

        dealHoleCards(game, deck);
        game.setDeck(deck.getCards());
        postBlinds(game);
        game.setPhase(GamePhase.PRE_FLOP);

        logger.info("Started new hand {} in game {}", game.getHandNumber(), gameId);
        return gameRepository.save(game);
    }

    // ------------------------------------------------------------------
    // Table seating
    //
    // A table exists in WAITING while players sit down, and only deals once
    // enough of them are seated. Every seat belongs to a signed-in account.
    // ------------------------------------------------------------------

    /**
     * Hands the action to a seat and starts its clock.
     *
     * <p>The one place the current seat changes, so that the deadline and the seat it
     * belongs to can never disagree. The deadline is written onto the table rather than
     * kept in the server's memory because every client has to be told the same one: a
     * client that starts its own countdown when it hears the action moved is timing its
     * own network round trip as much as the turn, which is why the same hand watched on
     * two devices showed two different amounts of time left.
     */
    private void giveTurnTo(Game game, int playerIndex) {
        game.setCurrentPlayerIndex(playerIndex);
        game.setTurnEndsAt(Instant.now().plusSeconds(game.getTurnSeconds()));
    }

    /**
     * Takes the clock off the table, for when nobody is being asked to act -- between
     * hands, or at a table that has nobody left to act.
     */
    private void clearTurnClock(Game game) {
        game.setTurnEndsAt(null);
    }

    /**
     * Gives the seat currently on the clock its full time, starting now.
     *
     * <p>A repair, not part of normal play: the deadline is set when the action is
     * handed to a seat. This covers a turn that somehow has none -- a table that was
     * mid-hand when a version without deadlines was replaced -- where the alternative is
     * a seat that is never timed out, or one timed out the instant it is noticed.
     */
    @CacheEvict(value = "games", key = "#gameId")
    public Game startTurnClock(UUID gameId, int seconds) {
        Game game = findGameById(gameId);
        game.setTurnEndsAt(Instant.now().plusSeconds(seconds));

        Game saved = gameRepository.save(game);
        notificationService.broadcastGameUpdate(saved);
        return saved;
    }

    /** Creates an empty table that players can sit down at. No cards are dealt. */
    public Game createTable(String name, int maxSeats, int smallBlind, int bigBlind) {
        if (maxSeats < MIN_SEATS_PER_TABLE || maxSeats > MAX_SEATS_PER_TABLE) {
            throw new IllegalArgumentException(
                    "Seats must be between " + MIN_SEATS_PER_TABLE + " and " + MAX_SEATS_PER_TABLE);
        }
        if (smallBlind <= 0 || bigBlind <= smallBlind) {
            throw new IllegalArgumentException("Big blind must be greater than small blind, and both positive");
        }

        Game game = new Game();
        game.setName(name == null || name.isBlank() ? "Table " + System.currentTimeMillis() % 100000 : name.trim());
        game.setMaxSeats(maxSeats);
        game.setSmallBlind(smallBlind);
        game.setBigBlind(bigBlind);
        game.setMinRaiseAmount(bigBlind);
        game.setTurnSeconds(turnSeconds);
        game.setTableStatus(TableStatus.WAITING);

        Game saved = gameRepository.save(game);
        logger.info("Created table {} ({}) with {} seats, blinds {}/{}",
                saved.getName(), saved.getId(), maxSeats, smallBlind, bigBlind);
        return saved;
    }

    /** Tables the lobby should show: open for seating or already running. */
    @Transactional(readOnly = true)
    public List<Game> listTables() {
        return gameRepository.findByTableStatusInOrderByCreatedAtDesc(
                List.of(TableStatus.WAITING, TableStatus.RUNNING));
    }

    /**
     * Seats a player at a table.
     *
     * <p>Joining a table whose hand is already in progress is allowed: the player takes a
     * free seat and is dealt in from the next hand, which is how a real cash game behaves.
     *
     * @param userId the signed-in account taking the seat; required
     */
    @CacheEvict(value = "games", key = "#gameId")
    public Game joinTable(UUID gameId, String playerName, int startingChips, UUID userId) {
        Game game = findGameById(gameId);

        if (game.getTableStatus() == TableStatus.CLOSED) {
            throw new IllegalStateException("This table is closed");
        }
        if (playerName == null || playerName.isBlank()) {
            throw new IllegalArgumentException("Player name is required");
        }
        // Every seat is owned by an account. Without that link there is no way to decide
        // whose hole cards a given client may see, so an unauthenticated seat cannot exist.
        if (userId == null) {
            throw new IllegalArgumentException("You must be signed in to take a seat");
        }

        String trimmedName = playerName.trim();

        // Coming back to a table you walked away from is a rejoin, not a second seat.
        // A seat given up mid-hand cannot be deleted on the spot, so it lingers marked
        // `leaving` until the next deal sweeps it -- and a table left with a single
        // player never deals, so it lingers indefinitely. Handing that seat back is what
        // stops a player's own abandoned seat locking them out of the table they just
        // left. This is checked before the name, so the seat wearing your name that you
        // are being turned away by is never your own.
        Optional<Player> ownSeat = game.getPlayers().stream()
                .filter(p -> userId.equals(p.getUserId()))
                .findFirst();
        if (ownSeat.isPresent()) {
            Player existing = ownSeat.get();
            if (!existing.isLeaving()) {
                throw new IllegalStateException("You are already seated at this table");
            }
            return reclaimSeat(game, existing, startingChips);
        }

        // Somebody else's seat wears this name. Two seats answering to the same name
        // would make the table unreadable, so this one cannot be taken.
        boolean nameTaken = game.getPlayers().stream()
                .anyMatch(p -> p.getName().equalsIgnoreCase(trimmedName));
        if (nameTaken) {
            throw new IllegalStateException("A player called '" + trimmedName + "' is already at this table");
        }

        int seat = game.findFreeSeat()
                .orElseThrow(() -> new IllegalStateException("This table is full"));

        Player player = new Player(trimmedName, startingChips);
        player.setSeatPosition(seat);
        player.setUserId(userId);
        game.addPlayer(player);

        // A player arriving mid-hand watches the rest of it from their seat and is dealt
        // in from the next hand. `folded` is how the engine skips them; `sittingOut` is
        // what stops the table presenting them as having folded a hand they never held.
        if (game.getTableStatus() == TableStatus.RUNNING) {
            player.setFolded(true);
            player.setSittingOut(true);
        }

        Game saved = gameRepository.save(game);
        // Counts as present from the moment they sit down, so a seat is never swept for
        // silence before its page has had a chance to check in for the first time.
        presenceService.touch(gameId, player.getId());
        playerStatisticsService.startSession(trimmedName);
        notificationService.broadcastGameUpdate(saved);

        logger.info("{} joined table {} in seat {} ({} of {} seats taken)",
                trimmedName, gameId, seat, saved.getPlayers().size(), saved.getMaxSeats());
        return saved;
    }

    /**
     * Removes a table from the poker room for good.
     *
     * <p>Any signed-in player may do this for now; it is a housekeeping tool for a room
     * that fills up with abandoned tables, not a table-owner permission, and it will be
     * narrowed once tables have owners.
     *
     * <p>Seats are deleted with the table -- they are rows that only mean anything as
     * part of it. Hand histories are not: they record hands that were genuinely played
     * and reference the table by id rather than by foreign key, so they outlive it.
     */
    @CacheEvict(value = "games", key = "#gameId")
    public void deleteTable(UUID gameId) {
        Game game = findGameById(gameId);

        // Said while the table still exists, so pages showing it are sent to the lobby
        // rather than left polling for a table the server can no longer describe.
        notificationService.broadcastTableClosed(game);

        String name = game.getName();
        int seatsTaken = game.getPlayers().size();

        game.getPlayers().forEach(p -> presenceService.forget(gameId, p.getId()));
        gameRepository.delete(game);

        logger.info("Table {} ({}) was removed with {} seats taken", name, gameId, seatsTaken);
    }

    /**
     * Gives up a seat and frees it for somebody else.
     *
     * <p>A player who leaves between hands is simply removed. One who leaves in the
     * middle of a hand cannot be: {@code currentPlayerIndex} and {@code dealerPosition}
     * are positions in the player list, so deleting an element re-points them at a
     * different seat and the table starts asking the wrong person to act. Instead they
     * are folded out of the live hand the way a real player abandoning a pot would be,
     * marked as leaving, and swept up when the next hand is dealt.
     *
     * <p>Either way they stop counting towards the two players a table needs, so the
     * table stops dealing rather than playing hand after hand against an empty seat.
     */
    @CacheEvict(value = "games", key = "#gameId")
    public Game leaveTable(UUID gameId, UUID playerId) {
        Game game = findGameById(gameId);
        Player player = findPlayerInGame(game, playerId);

        presenceService.forget(gameId, playerId);

        boolean midHand = game.getTableStatus() == TableStatus.RUNNING && !game.isFinished();
        if (midHand) {
            player.setLeaving(true);
            foldOutOfLiveHand(game, player);

            // Folding them out may have settled the hand there and then -- it does
            // whenever it leaves one player holding the pot. Once it has, nothing points
            // into the seat list by index any more, so the seat can go for real instead
            // of waiting for a deal that a table down to one player will never reach.
            if (game.getTableStatus() != TableStatus.RUNNING || game.isFinished()) {
                releaseSeat(game, player);
            }
        } else {
            releaseSeat(game, player);
        }

        Game saved = gameRepository.save(game);
        notificationService.broadcastGameUpdate(saved);

        logger.info("Player {} left table {}; {} players remain",
                player.getName(), gameId, readyPlayerCount(saved));
        return saved;
    }

    /**
     * Hands a seat back to the player who walked away from it.
     *
     * <p>Reusing the row rather than adding a second one keeps the seat list -- which
     * {@code currentPlayerIndex} and {@code dealerPosition} index into -- exactly the
     * length it was, and keeps the returning player in the seat their neighbours already
     * see them in. They buy in again, because the stack they left with went with them.
     */
    private Game reclaimSeat(Game game, Player seat, int startingChips) {
        seat.setLeaving(false);
        seat.setChips(startingChips);
        seat.setBetAmount(0);
        seat.setHasActed(false);
        seat.setAllIn(false);
        seat.clearHand();

        // Same rule as any other arrival: mid-hand you watch from your seat and are
        // dealt in from the next one.
        boolean handInProgress = game.getTableStatus() == TableStatus.RUNNING && !game.isFinished();
        seat.setFolded(handInProgress);
        seat.setSittingOut(handInProgress);

        Game saved = gameRepository.save(game);
        presenceService.touch(game.getId(), seat.getId());
        playerStatisticsService.startSession(seat.getName());
        notificationService.broadcastGameUpdate(saved);

        logger.info("{} rejoined table {} in seat {}", seat.getName(), game.getId(), seat.getSeatPosition());
        return saved;
    }

    /** Takes a seat out of the list for good. Only safe between hands. */
    private void releaseSeat(Game game, Player player) {
        presenceService.forget(game.getId(), player.getId());
        game.getPlayers().remove(player);
        player.setGame(null);
    }

    /**
     * Takes a departing player out of the hand being played.
     *
     * <p>Their chips in the pot stay there -- money that has been bet is the pot's, not
     * theirs -- which is exactly what folding means. The hand then has to be nudged
     * forward, because the table is otherwise left waiting on a seat that will never act:
     * either the action was theirs, or their exit leaves one player holding the pot.
     */
    private void foldOutOfLiveHand(Game game, Player player) {
        if (player.isFolded()) {
            return;
        }

        boolean wasTheirTurn = player.equals(game.getCurrentPlayer());
        player.setFolded(true);
        player.setHasActed(true);

        if (wasTheirTurn || game.getPlayersStillInHand().size() <= 1) {
            advanceGame(game);
        }
    }

    /**
     * How many players this table could actually deal a hand to.
     *
     * <p>Seats on the way out do not count, and neither do busted stacks. This is the
     * number the table's "at least two players" rule is about: not how many rows exist,
     * but how many people are there and able to play.
     */
    public int readyPlayerCount(Game game) {
        return (int) game.getPlayers().stream()
                .filter(p -> !p.isLeaving())
                .filter(p -> p.getChips() > 0)
                .count();
    }

    /**
     * Clears out seats that are no longer playing: players who left, and busted stacks.
     *
     * <p>Only ever called between hands. Doing this while a hand is live would shift every
     * index the hand is keeping -- whose turn it is, where the button sits -- onto the
     * wrong seat.
     */
    private void removeDepartedSeats(Game game) {
        game.getPlayers().removeIf(p -> {
            boolean departed = p.isLeaving() || p.getChips() <= 0;
            if (departed) {
                presenceService.forget(game.getId(), p.getId());
                p.setGame(null);
            }
            return departed;
        });
    }

    /** The seat a given account holds at a table, if it holds one. */
    @Transactional(readOnly = true)
    public Optional<Player> findSeatForUser(UUID gameId, UUID userId) {
        if (userId == null) {
            return Optional.empty();
        }
        return getGame(gameId).flatMap(game -> game.getPlayers().stream()
                .filter(p -> userId.equals(p.getUserId()))
                .findFirst());
    }

    /** Records that a seat's page is still open and watching. */
    public void markPresent(UUID gameId, UUID playerId) {
        presenceService.touch(gameId, playerId);
    }

    /**
     * Deals the first hand at a WAITING table. Uses the same dealing and blind-posting
     * path as every later hand, so seated players get an ordinary hand of poker.
     */
    @CacheEvict(value = "games", key = "#gameId")
    public Game startTableHand(UUID gameId) {
        Game game = findGameById(gameId);

        if (game.getTableStatus() == TableStatus.RUNNING) {
            throw new IllegalStateException("A hand is already in progress at this table");
        }
        if (game.getTableStatus() == TableStatus.CLOSED) {
            throw new IllegalStateException("This table is closed");
        }
        // Between hands is the one safe moment to compact the seat list: nothing is
        // pointing into it by index. Anyone who left mid-hand, and anyone who busted,
        // goes now -- before the count below decides whether there is a hand to deal.
        removeDepartedSeats(game);

        if (readyPlayerCount(game) < 2) {
            throw new IllegalStateException("At least 2 players with chips are needed to start a hand");
        }

        // A table deals its first hand into a clean Game, but every later hand has to
        // clear the previous one -- pot, board, winner, all-in flags -- and advance the
        // button and hand number. `isFinished` is the discriminator: it is only true once
        // a hand has actually been played out at this table.
        if (game.isFinished()) {
            game.resetForNewHand();
        } else {
            game.getPlayers().forEach(p -> {
                p.setFolded(false);
                p.setSittingOut(false);
            });
        }

        Deck deck = new Deck();
        deck.shuffle();
        dealHoleCards(game, deck);
        game.setDeck(deck.getCards());
        postBlinds(game);
        game.setPhase(GamePhase.PRE_FLOP);
        game.setTableStatus(TableStatus.RUNNING);

        Game saved = gameRepository.save(game);
        handHistoryService.startRecording(saved);
        notificationService.broadcastGameUpdate(saved);
        metricsService.incrementGamesCreated();
        metricsService.setActivePlayers(saved.getPlayers().size());

        logger.info("Dealt hand {} at table {} with {} players",
                saved.getHandNumber(), gameId, saved.getPlayers().size());
        return saved;
    }

    private void validatePlayerTurn(Game game, UUID playerId) {
        Player currentPlayer = game.getCurrentPlayer();

        
        
        if (currentPlayer == null)
            return;

        if (!currentPlayer.getId().equals(playerId)) {
            
            if (playerCanLegallyActOutOfTurn(game, playerId)) {
                return;
            }
            throw new IllegalStateException("It is not this player's turn");
        }
    }

    private boolean playerCanLegallyActOutOfTurn(Game game, UUID playerId) {
        return game.getPlayers().stream()
                .filter(Player::canAct)
                .count() == 1;
    }

    private void validatePlayerCanAct(Player player) {
        if (player.isFolded()) {
            throw new IllegalStateException("Player has already folded");
        }
        if (player.isAllIn()) {
            throw new IllegalStateException("Player is all-in and cannot act");
        }
    }

    private void dealHoleCards(Game game, Deck deck) {

        for (int round = 0; round < 2; round++) {
            for (Player player : game.getPlayers()) {
                if (player.getChips() > 0) {
                    player.addCardToHand(deck.drawCard());
                }
            }
        }
    }

    private void postBlinds(Game game) {
        List<Player> activePlayers = getActivePlayersInOrder(game);
        if (activePlayers.size() < 2)
            return;

        int dealerPos = game.getDealerPosition() % activePlayers.size();

        int sbPos = (dealerPos + 1) % activePlayers.size();

        int bbPos = (dealerPos + 2) % activePlayers.size();

        if (activePlayers.size() == 2) {
            sbPos = dealerPos;
            bbPos = (dealerPos + 1) % 2;
        }

        Player sbPlayer = activePlayers.get(sbPos);
        Player bbPlayer = activePlayers.get(bbPos);

        // Collect missed blinds from players who owe them (official poker rules)
        collectMissedBlinds(game, activePlayers, sbPlayer, bbPlayer);

        // Post small blind - player posts what they can (may be all-in)
        int sbAmount = sbPlayer.placeBet(game.getSmallBlind());
        game.setCurrentPot(game.getCurrentPot() + sbAmount);
        if (sbPlayer.getChips() == 0) {
            logger.info("Player {} is all-in posting small blind ({}/{})",
                    sbPlayer.getName(), sbAmount, game.getSmallBlind());
        }

        // Post big blind - player posts what they can (may be all-in)
        int bbAmount = bbPlayer.placeBet(game.getBigBlind());
        game.setCurrentPot(game.getCurrentPot() + bbAmount);
        if (bbPlayer.getChips() == 0) {
            logger.info("Player {} is all-in posting big blind ({}/{})",
                    bbPlayer.getName(), bbAmount, game.getBigBlind());
        }

        // Current bet should be the actual amount the BB posted (for short stack scenarios)
        // But minimum call should still be big blind for players who can afford it
        int actualCurrentBet = Math.max(sbPlayer.getBetAmount(), bbPlayer.getBetAmount());
        game.setCurrentBet(Math.max(actualCurrentBet, game.getBigBlind()));
        game.setLastRaiseAmount(game.getBigBlind());
        game.setMinRaiseAmount(game.getBigBlind());

        int firstToActPos = (bbPos + 1) % activePlayers.size();
        if (activePlayers.size() == 2) {
            firstToActPos = sbPos;
        }

        Player firstToAct = activePlayers.get(firstToActPos);
        giveTurnTo(game, game.getPlayers().indexOf(firstToAct));

        logger.debug("Blinds posted: {} (SB: {}), {} (BB: {})",
                sbPlayer.getName(), sbAmount, bbPlayer.getName(), bbAmount);
    }

    /**
     * Collects missed blinds from players who owe them according to official poker rules.
     * - Dead small blind: goes directly to pot (doesn't count as bet)
     * - Big blind: posted as live blind (counts as bet for calling purposes)
     * Players who were sitting out must post missed blinds to re-enter play.
     */
    private void collectMissedBlinds(Game game, List<Player> activePlayers,
                                      Player sbPlayer, Player bbPlayer) {
        for (Player player : activePlayers) {
            // Skip the current blind posters - they're paying regular blinds
            if (player.equals(sbPlayer) || player.equals(bbPlayer)) {
                continue;
            }

            int missedAmount = game.getMissedBlindAmount(player.getSeatPosition());
            if (missedAmount > 0) {
                // Player owes missed blinds
                int actualPosted = Math.min(missedAmount, player.getChips());
                if (actualPosted > 0) {
                    // Missed blinds go to pot as "dead money" (don't count toward player's bet)
                    player.setChips(player.getChips() - actualPosted);
                    game.setCurrentPot(game.getCurrentPot() + actualPosted);

                    logger.info("Player {} posted {} missed blind (dead money to pot)",
                            player.getName(), actualPosted);

                    // Clear the missed blind after posting
                    game.clearMissedBlind(player.getSeatPosition());

                    if (player.getChips() == 0) {
                        player.setAllIn(true);
                        logger.info("Player {} is all-in after posting missed blinds", player.getName());
                    }
                }
            }
        }
    }

    private List<Player> getActivePlayersInOrder(Game game) {
        return game.getPlayers().stream()
                .filter(p -> !p.isFolded() && p.getChips() >= 0)
                .toList();
    }

    private void handleFold(Game game, Player player) {
        player.setFolded(true);
        logger.debug("Player {} folded", player.getName());
    }

    private void handleCheck(Game game, Player player) {
        if (player.getBetAmount() < game.getCurrentBet()) {
            throw new IllegalStateException("Cannot check when facing a bet. Must call, raise, or fold.");
        }
        logger.debug("Player {} checked", player.getName());
    }

    private int handleCall(Game game, Player player) {
        int callAmount = game.getCurrentBet() - player.getBetAmount();
        if (callAmount <= 0) {

            return 0;
        }

        int actualCall = player.call(game.getCurrentBet());
        game.setCurrentPot(game.getCurrentPot() + actualCall);

        logger.debug("Player {} called {} (total bet: {})",
                player.getName(), actualCall, player.getBetAmount());
        return actualCall;
    }

    private int handleBet(Game game, Player player, int amount) {
        if (game.getCurrentBet() > 0) {
            throw new IllegalStateException("Cannot bet when there's already a bet. Use raise.");
        }

        if (amount < game.getBigBlind()) {
            throw new IllegalArgumentException("Bet must be at least the big blind");
        }

        int actualBet = player.placeBet(amount);
        game.setCurrentPot(game.getCurrentPot() + actualBet);
        game.setCurrentBet(actualBet);
        game.setLastRaiseAmount(actualBet);
        game.setMinRaiseAmount(actualBet);
        game.setLastAggressorId(player.getId()); // Track last aggressor for showdown order

        resetActedFlags(game, player);
        logger.debug("Player {} bet {}", player.getName(), actualBet);
        return actualBet;
    }

    private int handleRaise(Game game, Player player, int totalAmount) {
        int toCall = game.getCurrentBet() - player.getBetAmount();
        int playerTotalAvailable = player.getChips() + player.getBetAmount();

        // If player can't even call, they must fold or go all-in
        if (player.getChips() <= 0) {
            logger.warn("Player {} has no chips to raise, treating as check/call", player.getName());
            return 0;
        }

        // If total amount requested exceeds what player has, go all-in
        if (totalAmount >= playerTotalAvailable) {
            logger.info("Player {} going all-in with {} chips", player.getName(), player.getChips());
            int allInAmount = player.getChips();
            int actualBet = player.placeBet(allInAmount);
            game.setCurrentPot(game.getCurrentPot() + actualBet);

            // Only update current bet if it's higher than existing
            int newTotalBet = player.getBetAmount();
            if (newTotalBet > game.getCurrentBet()) {
                int raiseAmount = newTotalBet - game.getCurrentBet();
                game.setCurrentBet(newTotalBet);
                game.setLastRaiseAmount(raiseAmount);
                game.setLastAggressorId(player.getId()); // Track last aggressor
                if (raiseAmount >= game.getMinRaiseAmount()) {
                    game.setMinRaiseAmount(raiseAmount);
                }
                resetActedFlags(game, player);
            }
            return actualBet;
        }

        int raiseAmount = totalAmount - game.getCurrentBet();

        // If raise is less than minimum but player has more chips, it's an error
        // But if player doesn't have enough for min raise, allow all-in
        int minRaiseTotal = game.getCurrentBet() + game.getMinRaiseAmount();
        if (totalAmount < minRaiseTotal && playerTotalAvailable >= minRaiseTotal) {
            throw new IllegalArgumentException(
                    "Raise must be at least " + game.getMinRaiseAmount() + " more than current bet");
        }

        // If player can't afford min raise, go all-in
        if (totalAmount < minRaiseTotal) {
            logger.info("Player {} can't afford min raise, going all-in with {}", player.getName(), player.getChips());
            int allInAmount = player.getChips();
            int actualBet = player.placeBet(allInAmount);
            game.setCurrentPot(game.getCurrentPot() + actualBet);

            int newTotalBet = player.getBetAmount();
            if (newTotalBet > game.getCurrentBet()) {
                int actualRaise = newTotalBet - game.getCurrentBet();
                game.setCurrentBet(newTotalBet);
                game.setLastRaiseAmount(actualRaise);
                game.setLastAggressorId(player.getId()); // Track last aggressor
                resetActedFlags(game, player);
            }
            return actualBet;
        }

        int totalToAdd = toCall + raiseAmount;
        int actualBet = player.placeBet(totalToAdd);
        game.setCurrentPot(game.getCurrentPot() + actualBet);
        game.setCurrentBet(player.getBetAmount());
        game.setLastRaiseAmount(raiseAmount);
        game.setMinRaiseAmount(raiseAmount);
        game.setLastAggressorId(player.getId()); // Track last aggressor for showdown order

        resetActedFlags(game, player);
        logger.debug("Player {} raised to {}", player.getName(), player.getBetAmount());
        return actualBet;
    }

    private int handleAllIn(Game game, Player player) {
        int allInAmount = player.getChips();

        if (allInAmount <= 0) {
            logger.warn("Player {} tried to go all-in with no chips", player.getName());
            return 0;
        }

        logger.info("Player {} going ALL-IN with {} chips", player.getName(), allInAmount);

        int actualBet = player.placeBet(allInAmount);
        game.setCurrentPot(game.getCurrentPot() + actualBet);

        int playerTotalBet = player.getBetAmount();

        // If this all-in raises the current bet, update game state
        if (playerTotalBet > game.getCurrentBet()) {
            int raiseAmount = playerTotalBet - game.getCurrentBet();
            game.setCurrentBet(playerTotalBet);
            game.setLastRaiseAmount(raiseAmount);
            game.setLastAggressorId(player.getId()); // Track last aggressor for showdown order

            // Only update min raise if it's a valid raise amount
            if (raiseAmount >= game.getMinRaiseAmount()) {
                game.setMinRaiseAmount(raiseAmount);
            }

            // Reset acted flags so other players must respond
            resetActedFlags(game, player);
        }

        return actualBet;
    }

    private void resetActedFlags(Game game, Player excludePlayer) {
        for (Player p : game.getPlayers()) {
            if (!p.getId().equals(excludePlayer.getId()) && !p.isFolded() && !p.isAllIn()) {
                p.setHasActed(false);
            }
        }
    }

    private void advanceGame(Game game) {

        List<Player> playersInHand = game.getPlayersStillInHand();
        if (playersInHand.isEmpty()) {
            // Everybody walked out of the hand. There is no winner to pay and nobody left
            // to act, so the hand has to be closed out here -- left running, the table
            // would never return to WAITING and could never deal again or be sat at.
            logger.warn("Every player has left the hand at table {} - abandoning it", game.getId());
            game.setCurrentPot(0);
            game.setPhase(GamePhase.SHOWDOWN);
            game.setFinished(true);
            releaseTableForNextHand(game);
            return;
        }
        if (playersInHand.size() == 1) {

            awardPotToSingleWinner(game, playersInHand.get(0));
            return;
        }

        if (isBettingRoundComplete(game)) {
            advanceToNextPhase(game);
        } else {
            advanceToNextPlayer(game);
        }
    }

    private boolean isBettingRoundComplete(Game game) {
        List<Player> activePlayers = game.getPlayers().stream()
                .filter(p -> !p.isFolded())
                .toList();

        for (Player player : activePlayers) {
            if (!player.isAllIn()) {
                if (!player.hasActed()) {
                    return false;
                }
                if (player.getBetAmount() < game.getCurrentBet()) {
                    return false;
                }
            }
        }

        return true;
    }

    private void advanceToNextPlayer(Game game) {
        List<Player> players = game.getPlayers();
        int currentIndex = game.getCurrentPlayerIndex();
        int playersCount = players.size();

        if (playersCount == 0) {
            logger.warn("Cannot advance to next player - no players in game");
            return;
        }

        for (int i = 1; i <= playersCount; i++) {
            int nextIndex = (currentIndex + i) % playersCount;
            Player nextPlayer = players.get(nextIndex);

            if (nextPlayer.canAct()) {
                giveTurnTo(game, nextIndex);
                return;
            }
        }

        // Nobody left who can act, so nobody is on the clock.
        clearTurnClock(game);
        logger.warn("No active players found to advance to");
    }

    private void advanceToNextPhase(Game game) {

        for (Player player : game.getPlayers()) {
            player.resetBetForNewRound();
        }
        game.setCurrentBet(0);
        game.setMinRaiseAmount(game.getBigBlind());

        setFirstPlayerAfterDealer(game);

        switch (game.getPhase()) {
            case PRE_FLOP -> {
                game.setPhase(GamePhase.FLOP);
                dealCommunityCards(game, 3);
                logger.info("Dealing FLOP");
            }
            case FLOP -> {
                game.setPhase(GamePhase.TURN);
                dealCommunityCards(game, 1);
                logger.info("Dealing TURN");
            }
            case TURN -> {
                game.setPhase(GamePhase.RIVER);
                dealCommunityCards(game, 1);
                logger.info("Dealing RIVER");
            }
            case RIVER -> {
                game.setPhase(GamePhase.SHOWDOWN);
                resolveShowdown(game);
            }
            default -> logger.warn("Unexpected phase: {}", game.getPhase());
        }

        if (game.getPhase() != GamePhase.SHOWDOWN) {
            checkForAutoAdvance(game);
        }
    }

    private void setFirstPlayerAfterDealer(Game game) {
        List<Player> players = game.getPlayers();
        int dealerPos = game.getDealerPosition();

        for (int i = 1; i <= players.size(); i++) {
            int pos = (dealerPos + i) % players.size();
            Player player = players.get(pos);
            if (player.canAct()) {
                giveTurnTo(game, pos);
                return;
            }
        }

        clearTurnClock(game);
    }

    private void checkForAutoAdvance(Game game) {

        List<Player> canAct = game.getPlayers().stream()
                .filter(Player::canAct)
                .toList();

        if (canAct.size() <= 1) {

            while (game.getPhase() != GamePhase.SHOWDOWN) {
                autoAdvancePhase(game);
            }
        }
    }

    private void autoAdvancePhase(Game game) {
        switch (game.getPhase()) {
            case PRE_FLOP -> {
                game.setPhase(GamePhase.FLOP);
                dealCommunityCards(game, 3);
            }
            case FLOP -> {
                game.setPhase(GamePhase.TURN);
                dealCommunityCards(game, 1);
            }
            case TURN -> {
                game.setPhase(GamePhase.RIVER);
                dealCommunityCards(game, 1);
            }
            case RIVER -> {
                game.setPhase(GamePhase.SHOWDOWN);
                resolveShowdown(game);
            }
        }
    }

    private void dealCommunityCards(Game game, int count) {

        if (!game.getDeck().isEmpty()) {
            game.getDeck().remove(0);
        }

        for (int i = 0; i < count && !game.getDeck().isEmpty(); i++) {
            game.addCommunityCard(game.getDeck().remove(0));
        }
    }

    public ShowdownResult resolveShowdown(Game game) {
        logger.info("Resolving showdown for game {}", game.getId());

        List<Player> playersInHand = game.getPlayersStillInHand();
        List<WinnerInfo> allWinners = new ArrayList<>();

        // Order players for showdown according to official rules:
        // 1. Last aggressor shows first
        // 2. If no aggression, first active player after button shows first
        List<Player> showdownOrder = getShowdownOrder(game, playersInHand);
        logger.info("Showdown order: {}", showdownOrder.stream()
                .map(Player::getName)
                .collect(Collectors.joining(", ")));

        List<PotInfo> pots = calculatePots(game);

        for (PotInfo pot : pots) {
            List<Player> eligiblePlayers = playersInHand.stream()
                    .filter(p -> pot.eligiblePlayerIds.contains(p.getId()))
                    .toList();

            if (eligiblePlayers.isEmpty())
                continue;

            Map<Player, HandRanking> rankings = evaluateHands(eligiblePlayers, game.getCommunityCards());
            List<Player> potWinners = findBestHands(rankings);

            if (potWinners.isEmpty()) {
                logger.warn("No winners found for pot - skipping distribution");
                continue;
            }

            int winAmount = pot.amount / potWinners.size();
            int remainder = pot.amount % potWinners.size();

            for (int i = 0; i < potWinners.size(); i++) {
                Player winner = potWinners.get(i);
                int amount = winAmount + (i == 0 ? remainder : 0);
                winner.addWinnings(amount);

                HandRanking ranking = rankings.get(winner);
                allWinners.add(new WinnerInfo(
                        winner.getId(),
                        winner.getName(),
                        amount,
                        ranking.getDescription(),
                        new ArrayList<>(winner.getHand())));

                playerStatisticsService.recordShowdown(winner.getName(), true);
                playerStatisticsService.recordWin(winner.getName(), amount);
                if (winner.isAllIn()) {
                    playerStatisticsService.recordAllInResult(winner.getName(), true);
                }

                logger.info("Player {} wins {} with {}",
                        winner.getName(), amount, ranking.getDescription());
            }

            for (Player loser : eligiblePlayers) {
                if (!potWinners.contains(loser)) {
                    playerStatisticsService.recordShowdown(loser.getName(), false);
                    if (loser.isAllIn()) {
                        playerStatisticsService.recordAllInResult(loser.getName(), false);
                    }
                }
            }
        }

        game.setFinished(true);
        game.setCurrentPot(0);
        releaseTableForNextHand(game);

        if (!allWinners.isEmpty()) {

            WinnerInfo mainWinner = allWinners.stream()
                    .max(Comparator.comparingInt(WinnerInfo::getAmountWon))
                    .orElse(allWinners.get(0));

            game.setWinnerName(mainWinner.getPlayerName());
            game.setWinningHandDescription(mainWinner.getHandDescription());
            game.setWinningAmount(mainWinner.getAmountWon());
            game.getWinnerIds().clear();
            allWinners.forEach(w -> game.getWinnerIds().add(w.getPlayerId()));
        }

        int totalWon = allWinners.stream().mapToInt(WinnerInfo::getAmountWon).sum();
        String message = buildWinMessage(allWinners);

        ShowdownResult result = new ShowdownResult(allWinners, totalWon, message);

        if (!allWinners.isEmpty()) {
            WinnerInfo mainWinner = allWinners.get(0);
            handHistoryService.recordCommunityCards(game.getId(), game.getCommunityCards());
            handHistoryService.finishRecording(game.getId(),
                    mainWinner.getPlayerName(),
                    mainWinner.getHandDescription(),
                    totalWon);
        }

        notificationService.broadcastShowdown(game, result);

        return result;
    }

    /**
     * Determines the showdown order according to official poker rules:
     * 1. If there was aggression (bet/raise) in the final betting round, the last aggressor shows first
     * 2. If no aggression (all checks or all-in situations), first active player after button shows first
     * 3. Subsequent players show in clockwise order from the first player
     */
    private List<Player> getShowdownOrder(Game game, List<Player> playersInHand) {
        List<Player> orderedPlayers = new ArrayList<>();

        if (playersInHand.isEmpty()) {
            return orderedPlayers;
        }

        // Find starting position for showdown
        int startIndex;
        Player lastAggressor = game.getLastAggressor();

        if (lastAggressor != null && playersInHand.contains(lastAggressor)) {
            // Last aggressor shows first
            startIndex = playersInHand.indexOf(lastAggressor);
            logger.debug("Last aggressor {} shows first", lastAggressor.getName());
        } else {
            // No aggression - first active player after dealer shows first
            int dealerPos = game.getDealerPosition();
            List<Player> allPlayers = game.getPlayers();

            // Find first player in hand after dealer
            startIndex = 0;
            for (int i = 1; i <= allPlayers.size(); i++) {
                int checkPos = (dealerPos + i) % allPlayers.size();
                Player checkPlayer = allPlayers.get(checkPos);
                if (playersInHand.contains(checkPlayer)) {
                    startIndex = playersInHand.indexOf(checkPlayer);
                    logger.debug("No aggressor - {} (first after dealer) shows first", checkPlayer.getName());
                    break;
                }
            }
        }

        // Build ordered list starting from startIndex
        for (int i = 0; i < playersInHand.size(); i++) {
            int index = (startIndex + i) % playersInHand.size();
            orderedPlayers.add(playersInHand.get(index));
        }

        return orderedPlayers;
    }

    /**
     * Returns a multiplayer table to WAITING once its hand is over.
     *
     * <p>Without this the table stays RUNNING forever: {@code startTableHand} refuses to
     * deal into a running table, so no second hand could ever start and anyone who sat
     * down mid-hand would wait for a hand that never came.
     */
    private void releaseTableForNextHand(Game game) {
        if (game.getTableStatus() == TableStatus.RUNNING) {
            game.setTableStatus(TableStatus.WAITING);
        }

        // Nobody is being asked to act between hands. Leaving the last turn's deadline
        // on the table is what had a timer draining away over the winner's seat while
        // the result was being shown.
        clearTurnClock(game);
    }

    private void awardPotToSingleWinner(Game game, Player winner) {
        int potAmount = game.getCurrentPot();
        winner.addWinnings(potAmount);

        game.setWinnerName(winner.getName());
        game.setWinningHandDescription("All opponents folded");
        game.setWinningAmount(potAmount);
        game.getWinnerIds().clear();
        game.getWinnerIds().add(winner.getId());
        game.setCurrentPot(0);
        game.setFinished(true);
        game.setPhase(GamePhase.SHOWDOWN);
        releaseTableForNextHand(game);

        playerStatisticsService.recordWin(winner.getName(), potAmount);

        handHistoryService.finishRecording(game.getId(),
                winner.getName(),
                "All opponents folded",
                potAmount);

        logger.info("Player {} wins {} - all opponents folded", winner.getName(), potAmount);
    }

    private List<PotInfo> calculatePots(Game game) {
        List<Player> playersInHand = game.getPlayersStillInHand();

        List<Integer> allInAmounts = playersInHand.stream()
                .filter(Player::isAllIn)
                .map(Player::getTotalBetInRound)
                .distinct()
                .sorted()
                .toList();

        if (allInAmounts.isEmpty()) {

            List<UUID> eligibleIds = playersInHand.stream()
                    .map(Player::getId)
                    .toList();
            return List.of(new PotInfo(game.getCurrentPot(), eligibleIds));
        }

        List<PotInfo> pots = new ArrayList<>();
        int previousLevel = 0;

        for (int level : allInAmounts) {
            int potAmount = 0;
            List<UUID> eligibleIds = new ArrayList<>();

            for (Player p : playersInHand) {
                int contribution = Math.min(p.getTotalBetInRound(), level) - previousLevel;
                if (contribution > 0) {
                    potAmount += contribution;
                }
                if (p.getTotalBetInRound() >= level) {
                    eligibleIds.add(p.getId());
                }
            }

            if (potAmount > 0) {
                pots.add(new PotInfo(potAmount, eligibleIds));
            }
            previousLevel = level;
        }

        int maxAllIn = allInAmounts.get(allInAmounts.size() - 1);
        int mainPotAmount = 0;
        List<UUID> mainPotEligible = new ArrayList<>();

        for (Player p : playersInHand) {
            int extraContribution = p.getTotalBetInRound() - maxAllIn;
            if (extraContribution > 0) {
                mainPotAmount += extraContribution;
                mainPotEligible.add(p.getId());
            } else if (p.getTotalBetInRound() >= maxAllIn) {
                mainPotEligible.add(p.getId());
            }
        }

        if (mainPotAmount > 0 && !mainPotEligible.isEmpty()) {
            pots.add(new PotInfo(mainPotAmount, mainPotEligible));
        }

        return pots;
    }

    private Map<Player, HandRanking> evaluateHands(List<Player> players, List<Card> communityCards) {
        Map<Player, HandRanking> rankings = new HashMap<>();

        for (Player player : players) {
            HandRanking ranking = handEvaluator.evaluate(player.getHand(), communityCards);
            if (ranking != null) {
                rankings.put(player, ranking);
            }
        }

        return rankings;
    }

    private List<Player> findBestHands(Map<Player, HandRanking> rankings) {
        if (rankings.isEmpty())
            return List.of();

        HandRanking bestRanking = rankings.values().stream()
                .max(Comparator.naturalOrder())
                .orElse(null);

        if (bestRanking == null)
            return List.of();

        return rankings.entrySet().stream()
                .filter(e -> e.getValue().compareTo(bestRanking) == 0)
                .map(Map.Entry::getKey)
                .toList();
    }

    private String buildWinMessage(List<WinnerInfo> winners) {
        if (winners.isEmpty())
            return "No winner";

        if (winners.size() == 1) {
            WinnerInfo w = winners.get(0);
            return String.format("%s wins %d with %s",
                    w.getPlayerName(), w.getAmountWon(), w.getHandDescription());
        }

        return winners.stream()
                .map(w -> String.format("%s wins %d", w.getPlayerName(), w.getAmountWon()))
                .collect(Collectors.joining(", "));
    }

    private record PotInfo(int amount, List<UUID> eligiblePlayerIds) {
    }

    private Game findGameById(UUID gameId) {
        return gameRepository.findById(gameId)
                .orElseThrow(() -> new NoSuchElementException("Game not found: " + gameId));
    }

    private Player findPlayerInGame(Game game, UUID playerId) {
        return game.getPlayers().stream()
                .filter(p -> p.getId().equals(playerId))
                .findFirst()
                .orElseThrow(() -> new NoSuchElementException("Player not found: " + playerId));
    }
}
