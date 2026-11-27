package com.truholdem.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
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
import com.truholdem.model.HandHistory;
import com.truholdem.model.HandRanking;
import com.truholdem.model.GamePhase;
import com.truholdem.model.Player;
import com.truholdem.model.PlayerAction;
import com.truholdem.model.PotShare;
import com.truholdem.model.Pots;
import com.truholdem.model.TableStatus;
import com.truholdem.repository.GameRepository;
import com.truholdem.repository.UserRepository;

@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
public class PokerGameService {

    private static final Logger logger = LoggerFactory.getLogger(PokerGameService.class);

    /** Heads-up is the smallest real table; 10 is the largest a Hold'em table seats. */
    private static final int MIN_SEATS_PER_TABLE = 2;
    private static final int MAX_SEATS_PER_TABLE = 10;

    /** Timeouts in a row after which a tournament seat is treated as away. */
    static final int ABSENT_AFTER_TIMEOUTS = 2;

    /** The clock an away tournament seat gets. */
    static final int ABSENT_TURN_SECONDS = 5;

    private final GameRepository gameRepository;
    private final HandEvaluator handEvaluator;
    private final HandHistoryService handHistoryService;
    private final PlayerStatisticsService playerStatisticsService;
    private final GameNotificationService notificationService;
    private final GameMetricsService metricsService;
    private final TablePresenceService presenceService;

    /** A cash buy-in is between 40 and 100 big blinds. */
    public static final int MIN_BUY_IN_BIG_BLINDS = 40;
    public static final int MAX_BUY_IN_BIG_BLINDS = 100;

    /** A refill is a buy-in, so it has the same range. */
    static final int MIN_REFILL_BIG_BLINDS = MIN_BUY_IN_BIG_BLINDS;
    static final int MAX_REFILL_BIG_BLINDS = MAX_BUY_IN_BIG_BLINDS;

    /** The most seats a cash table can have. Tournament tables have their own limit. */
    public static final int MAX_CASH_SEATS = 6;

    /** How long a seat has to act. The same figure the table clock enforces. */
    private final int turnSeconds;

    /**
     * The pause between streets of an all-in runout. Zero deals the whole board at once,
     * which is what the unit tests rely on.
     */
    private final long runoutStepMillis;

    /** How long a busted cash-table seat is held for its player to refill. */
    private final int refillSeconds;

    /** Where a seat's picture comes from. Null when not wired (unit tests). */
    private final UserRepository userRepository;

    private final PlayRecorder recorder;

    /**
     * Whether cash tables offer straddles. On wherever Spring builds this service; off in
     * one built by hand, as the unit tests do, so a test of something else is not stopped
     * at the start of every hand by a straddle decision -- the straddle tests turn it on.
     */
    private boolean straddles;

    @Value("${app.table.straddles:true}")
    public void setStraddles(boolean straddles) {
        this.straddles = straddles;
    }

    /** Plays every all-in runout at once and looks up no pictures; for tests. */
    public PokerGameService(
            GameRepository gameRepository,
            HandEvaluator handEvaluator,
            HandHistoryService handHistoryService,
            PlayerStatisticsService playerStatisticsService,
            GameNotificationService notificationService,
            GameMetricsService metricsService,
            TablePresenceService presenceService,
            int turnSeconds) {
        this(gameRepository, handEvaluator, handHistoryService, playerStatisticsService, notificationService,
                metricsService, presenceService, turnSeconds, 0, 300, null, new PlayRecorder());
        // Tests know who has the first button: the lowest seat. Live tables draw for it.
        this.firstButton = n -> 0;
    }

    @Autowired
    public PokerGameService(
            GameRepository gameRepository,
            HandEvaluator handEvaluator,
            HandHistoryService handHistoryService,
            PlayerStatisticsService playerStatisticsService,
            GameNotificationService notificationService,
            GameMetricsService metricsService,
            TablePresenceService presenceService,
            @Value("${app.table.turn-seconds:40}") int turnSeconds,
            @Value("${app.table.runout-step-millis:1800}") long runoutStepMillis,
            @Value("${app.table.refill-seconds:300}") int refillSeconds,
            UserRepository userRepository,
            PlayRecorder recorder) {
        this.gameRepository = gameRepository;
        this.handEvaluator = handEvaluator;
        this.handHistoryService = handHistoryService;
        this.playerStatisticsService = playerStatisticsService;
        this.notificationService = notificationService;
        this.metricsService = metricsService;
        this.presenceService = presenceService;
        this.turnSeconds = turnSeconds;
        this.runoutStepMillis = runoutStepMillis;
        this.refillSeconds = refillSeconds;
        this.userRepository = userRepository;
        this.recorder = recorder;
    }

    @CacheEvict(value = "games", key = "#gameId")
    public Game playerAct(UUID gameId, UUID playerId, PlayerAction action, int amount) {
        return act(gameId, playerId, action, amount, false, null, null);
    }

    /**
     * Applies a player's action, guarded against repeats and against a table that has moved on.
     *
     * @param actionId         the client's id for this action; the same id again is the same
     *                         action retried and is not applied a second time. Optional.
     * @param expectedSequence the {@link Game#getActionSequence() action sequence} the client saw
     *                         when the action was chosen; refused if the table has moved on
     *                         since. Optional.
     */
    @CacheEvict(value = "games", key = "#gameId")
    public Game playerAct(UUID gameId, UUID playerId, PlayerAction action, int amount,
                          String actionId, Integer expectedSequence) {
        return act(gameId, playerId, action, amount, false, actionId, expectedSequence);
    }

    /**
     * Acts for a seat whose turn clock ran out.
     *
     * <p>Separate from {@link #playerAct} so the table can tell a player who acted from one
     * the clock acted for: the second is counted, and a seat that keeps timing out gets a
     * shorter clock at a tournament table rather than stalling every hand.
     *
     * @param expectedSequence the action sequence the clock saw when it found the turn expired.
     *                         If the player acted in the meantime the sequence has moved on and
     *                         the clock's action is refused, so the two can never both apply.
     */
    @CacheEvict(value = "games", key = "#gameId")
    public Game playerActOnTimeout(UUID gameId, UUID playerId, PlayerAction action, Integer expectedSequence) {
        return act(gameId, playerId, action, 0, true, null, expectedSequence);
    }

    /** Acts for a seat whose turn clock ran out. See {@link #playerActOnTimeout(UUID, UUID, PlayerAction, Integer)}. */
    @CacheEvict(value = "games", key = "#gameId")
    public Game playerActOnTimeout(UUID gameId, UUID playerId, PlayerAction action) {
        return act(gameId, playerId, action, 0, true, null, null);
    }

    private Game act(UUID gameId, UUID playerId, PlayerAction action, int amount, boolean timedOut,
                     String actionId, Integer expectedSequence) {
        return metricsService.timeActionProcessing(() -> {
            Game game = findGameById(gameId);
            Player player = findPlayerInGame(game, playerId);

            // The same action again -- a double click, a request resent after a dropped
            // response -- has already been applied: answer with the table as it now is.
            if (actionId != null && actionId.equals(player.getLastActionId())) {
                logger.debug("Action {} by {} already applied; not applying it again", actionId, player.getName());
                return game;
            }
            // Before the first deal and between hands the table still has a "current
            // player" left over, and everybody's cards are either none or the last hand's.
            if (game.getTableStatus() != TableStatus.RUNNING || game.isFinished()) {
                throw new IllegalStateException("No hand is being played at this table");
            }
            if (game.getRunoutNextAt() != null) {
                throw new IllegalStateException("The board is being run out; there is nothing to act on");
            }
            if (game.isStraddleOpen()) {
                throw new IllegalStateException("The straddles are being decided; the betting starts after them");
            }
            if (expectedSequence != null && expectedSequence != game.getActionSequence()) {
                throw new IllegalStateException("The table has moved on since this action was chosen");
            }
            if (timedOut && game.getTurnEndsAt() != null && Instant.now().isBefore(game.getTurnEndsAt())) {
                throw new IllegalStateException("This turn has not run out");
            }
            validatePlayerTurn(game, playerId);
            validatePlayerCanAct(player);

            player.setConsecutiveTimeouts(timedOut ? player.getConsecutiveTimeouts() + 1 : 0);
            // A seat that was drawing on its time bank pays for the time it used.
            player.settleTimeBank(Instant.now());
            if (timedOut) {
                sitOutAfterRepeatedTimeouts(game, player);
            }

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
            // Where this seat last acted, which decides whether it may raise again this round.
            player.setActedBetLevel(game.getCurrentBet());
            if (actionId != null) {
                player.setLastActionId(actionId.length() > 64 ? actionId.substring(0, 64) : actionId);
            }

            int moved = actualAmount;
            GamePhase street = game.getPhase();
            boolean allIn = player.isAllIn();
            boolean cash = !game.isTournamentTable();
            recorder.record(() -> {
                handHistoryService.recordAction(gameId, player, action, moved, street);
                // Tournament chips are not money: they stay out of the cash statistics.
                if (cash) {
                    playerStatisticsService.recordAction(player.getName(), action.name());
                    if (allIn) {
                        playerStatisticsService.recordAllIn(player.getName());
                    }
                }
            });

            advanceGame(game);

            // Broadcast after the turn has moved, not before. Announcing the action first
            // sends every other client a state whose currentPlayerIndex still points at
            // the player who just acted -- their tables sat on "waiting for" the folder
            // and the next player was never given their buttons. The acting client hid
            // this from itself by re-reading over REST; nobody else got a second chance.
            notificationService.broadcastPlayerAction(game, player, action.name(), actualAmount);

            List<String> violations = game.stateViolations();
            if (!violations.isEmpty()) {
                logger.error("Table {} is in an impossible state after {} by {}: {}", gameId, action, player.getName(), violations);
            }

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

    /**
     * The table as it stands now, read past the cache: for deciding whose seat is whose, and
     * for every read a player's page is drawn from.
     *
     * <p>A read that overlaps a seating change can put the table back into the cache as it
     * was before the change, and it stays there until something else evicts it. Asked
     * whether a seat just taken exists, it says no, and the new player is refused their own
     * seat. Shown to a player it is not a moment out of date but stuck there: the player
     * waiting alone keeps being told nobody has sat down, however often the page is
     * reloaded, until some later change happens to evict it.
     */
    @Transactional(readOnly = true)
    public Optional<Game> loadGame(UUID gameId) {
        return gameRepository.findById(gameId);
    }

    /**
     * Deals the next hand at a cash table.
     *
     * <p>It once dealt without asking whether a hand was being played, so any player could
     * wipe out one they were losing, with everybody's bets in it.
     */
    @CacheEvict(value = "games", key = "#gameId")
    public Game startNewHand(UUID gameId) {
        return startTableHand(gameId);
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
        game.nextActionSequence();
        game.setTurnEndsAt(Instant.now().plusSeconds(turnSecondsFor(game, game.getPlayers().get(playerIndex))));
    }

    /**
     * How long this seat gets for this turn.
     *
     * <p>The table's full clock, except for a tournament player the clock has already had
     * to act for twice running. Tournament chips are never taken off the table, so an
     * absent player keeps being dealt in and blinded off (TDA rule 30) -- and without this
     * every hand at their table would sit through their full turn clock waiting for
     * somebody who is not coming back. Acting for themselves gives them the full clock again.
     */
    private int turnSecondsFor(Game game, Player player) {
        if (game.isTournamentTable() && player.getConsecutiveTimeouts() >= ABSENT_AFTER_TIMEOUTS) {
            return Math.min(game.getTurnSeconds(), ABSENT_TURN_SECONDS);
        }
        return game.getTurnSeconds();
    }

    /**
     * Takes the clock off the table, for when nobody is being asked to act -- between
     * hands, or at a table that has nobody left to act.
     */
    private void clearTurnClock(Game game) {
        game.setTurnEndsAt(null);
    }

    /**
     * Moves the turn on from a seat that has none to take: one that has folded or is all
     * in, or no seat at all.
     *
     * <p>A repair, not part of normal play. The clock does not act for such a seat and
     * nobody else may act out of turn, so a table left like this -- by an older version,
     * say -- would never move again.
     */
    @CacheEvict(value = "games", key = "#gameId")
    public Game passTurnOn(UUID gameId) {
        Game game = findGameById(gameId);
        Player current = game.getCurrentPlayer();
        boolean stuck = game.getTableStatus() == TableStatus.RUNNING && !game.isFinished()
                && game.getRunoutNextAt() == null && (current == null || !current.canAct());
        if (!stuck) {
            return game;
        }

        logger.warn("Table {} was waiting on {}, who has no turn to take; moving it on",
                gameId, current == null ? "nobody" : current.getName());
        advanceGame(game);

        Game saved = gameRepository.save(game);
        notificationService.broadcastGameUpdate(saved);
        return saved;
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
        // A fresh clock (after a restart) is not time-bank time: the bank is not charged for it.
        Player current = game.getCurrentPlayer();
        if (current != null) {
            current.setTimeBankStartedAt(null);
        }

        Game saved = gameRepository.save(game);
        notificationService.broadcastGameUpdate(saved);
        return saved;
    }

    /** Creates an empty table that players can sit down at. No cards are dealt. */
    public Game createTable(String name, int maxSeats, int smallBlind, int bigBlind) {
        return createTable(name, maxSeats, smallBlind, bigBlind, null);
    }

    /**
     * Creates an empty table owned by the account that asked for it: the account that may
     * later remove it. No cards are dealt.
     */
    public Game createTable(String name, int maxSeats, int smallBlind, int bigBlind, UUID ownerId) {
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
        game.setCreatedByUserId(ownerId);

        Game saved = gameRepository.save(game);
        logger.info("Created table {} ({}) with {} seats, blinds {}/{}",
                saved.getName(), saved.getId(), maxSeats, smallBlind, bigBlind);
        return saved;
    }

    /**
     * Tables the lobby shows: the room's own cash tables (see {@code LobbyTableService}),
     * open for seating or already running, lowest stakes first.
     *
     * <p>Any other table -- made through the API, or left from before the lobby had a fixed
     * list -- is not advertised here, but nothing about it changes: whoever is seated there
     * still plays there, and finds it under their own tables.
     */
    @Transactional(readOnly = true)
    public List<Game> listTables() {
        return gameRepository.findLobbyTables(List.of(TableStatus.WAITING, TableStatus.RUNNING));
    }

    /**
     * Makes a table one of the lobby's, or keeps one in line with its configuration: the
     * key and name always, the blinds and seats only while nobody is sitting there --
     * changing the stakes under somebody who bought in for the old ones is not on.
     *
     * @return the table, with its stakes as they now are
     */
    @CacheEvict(value = "games", key = "#gameId")
    public Game configureLobbyTable(UUID gameId, String lobbyKey, String name, int smallBlind, int bigBlind,
                                    int maxSeats) {
        Game game = findGameById(gameId);
        rejectTournamentTable(game, "A tournament table cannot be a lobby table");

        boolean changed = !lobbyKey.equals(game.getLobbyKey()) || !name.equals(game.getName());
        game.setLobbyKey(lobbyKey);
        game.setName(name);

        boolean stakesChange = game.getSmallBlind() != smallBlind || game.getBigBlind() != bigBlind
                || game.getMaxSeats() != maxSeats;
        if (stakesChange && game.getPlayers().isEmpty()) {
            game.setSmallBlind(smallBlind);
            game.setBigBlind(bigBlind);
            game.setMinRaiseAmount(bigBlind);
            game.setMaxSeats(maxSeats);
            changed = true;
        } else if (stakesChange) {
            logger.warn("Lobby table {} ({}) has players, so it stays at {}/{} with {} seats until it is empty; "
                            + "configured {}/{} with {} seats", name, gameId, game.getSmallBlind(), game.getBigBlind(),
                    game.getMaxSeats(), smallBlind, bigBlind, maxSeats);
        }
        // Unchanged, it is not written: a restart in the middle of a hand leaves that hand's
        // table alone rather than racing the table clock for it.
        return changed ? gameRepository.save(game) : game;
    }

    /**
     * Takes a table out of the lobby. It is not deleted -- anybody sitting there plays on,
     * and finds it under their own tables -- it is just no longer advertised.
     */
    @CacheEvict(value = "games", key = "#gameId")
    public Game retireLobbyTable(UUID gameId) {
        Game game = findGameById(gameId);
        game.setLobbyKey(null);
        return gameRepository.save(game);
    }

    /**
     * The tables an account is seated at: what "My Tables" lists, and what a page that
     * has just been refreshed opens again. A seat its player has given up does not
     * count, nor does watching a table, which holds no seat at all.
     */
    @Transactional(readOnly = true)
    public List<Game> listTablesForUser(UUID userId) {
        if (userId == null) {
            return List.of();
        }
        return gameRepository.findTablesSeatingUser(userId, List.of(TableStatus.WAITING, TableStatus.RUNNING));
    }

    /**
     * Where Quick Join puts a player: a lobby table with a free seat that they are not
     * already at.
     *
     * <p>Tables at the stakes of the one they are looking at come first, then the
     * nearest stakes to it; at the same stakes a table with players beats an empty one,
     * and a busier table a quieter one, so they are dealt in soonest. The seat itself is
     * not chosen here: the buy-in takes whichever is free when it is confirmed, which a
     * seat picked now might not still be.
     *
     * @param nearTableId the table on the player's screen, whose stakes to match; null for any
     */
    @Transactional(readOnly = true)
    public Optional<Game> findQuickJoinTable(UUID userId, UUID nearTableId) {
        if (userId == null) {
            return Optional.empty();
        }
        Integer nearBigBlind = nearTableId == null ? null : getGame(nearTableId)
                .filter(table -> !table.isTournamentTable())
                .map(Game::getBigBlind)
                .orElse(null);

        Comparator<Game> best = Comparator
                .comparingDouble((Game table) -> stakesApart(table, nearBigBlind))
                .thenComparing(table -> seatedCount(table) == 0)
                .thenComparing(Comparator.comparingInt(PokerGameService::seatedCount).reversed())
                .thenComparing(Game::getName, Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER));

        return listTables().stream()
                .filter(Game::isJoinable)
                // Not a table they are at, nor one they are on the way out of.
                .filter(table -> table.getPlayers().stream().noneMatch(p -> userId.equals(p.getUserId())))
                .min(best);
    }

    /** How far apart two tables' stakes are, as a ratio, so 20 is as far from 40 as 40 from 80. */
    private static double stakesApart(Game table, Integer nearBigBlind) {
        if (nearBigBlind == null || nearBigBlind <= 0 || table.getBigBlind() <= 0) {
            return 0;
        }
        return Math.abs(Math.log((double) table.getBigBlind() / nearBigBlind));
    }

    /** Players sitting at a table, not counting any on their way out. */
    private static int seatedCount(Game table) {
        return (int) table.getPlayers().stream().filter(p -> !p.isLeaving()).count();
    }

    /**
     * Every table that is open or dealing, tournament tables included. The table clock
     * uses this: a tournament seat that runs out of time is acted for exactly as a cash
     * seat is.
     */
    @Transactional(readOnly = true)
    public List<Game> listLiveTables() {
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
        return seatPlayer(findGameById(gameId), playerName, startingChips, userId, null);
    }

    /**
     * A cash player buying in, from the table: the stack they chose, in the seat they
     * picked (or the first free one when they did not pick).
     *
     * <p>This is the door players come through, so the cash-game rules live here rather
     * than in {@link #joinTable}: a buy-in is between {@value #MIN_BUY_IN_BIG_BLINDS} and
     * {@value #MAX_BUY_IN_BIG_BLINDS} big blinds, and a seat asked for has to exist and be
     * free. Seating writes the table row too, so its version moves: of two players
     * reaching for the same seat at the same moment, the second one's write is refused
     * rather than both being seated in it.
     *
     * @param seatPosition the seat asked for, or null for any free one
     */
    @CacheEvict(value = "games", key = "#gameId")
    public Game takeSeat(UUID gameId, String playerName, int buyIn, UUID userId, Integer seatPosition) {
        Game game = findGameById(gameId);
        rejectTournamentTable(game, "Tournament seats are assigned by the tournament");

        int min = game.getBigBlind() * MIN_BUY_IN_BIG_BLINDS;
        int max = game.getBigBlind() * MAX_BUY_IN_BIG_BLINDS;
        if (buyIn < min || buyIn > max) {
            throw new IllegalArgumentException("Buy-in must be between " + min + " and " + max
                    + " (" + MIN_BUY_IN_BIG_BLINDS + " to " + MAX_BUY_IN_BIG_BLINDS + " big blinds)");
        }
        if (seatPosition != null && (seatPosition < 0 || seatPosition >= game.getMaxSeats())) {
            throw new IllegalArgumentException("This table has no seat " + (seatPosition + 1));
        }

        return seatPlayer(game, playerName, buyIn, userId, seatPosition);
    }

    private Game seatPlayer(Game game, String playerName, int startingChips, UUID userId, Integer requestedSeat) {
        UUID gameId = game.getId();
        rejectTournamentTable(game, "Tournament seats are assigned by the tournament");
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

        int seat;
        if (requestedSeat != null) {
            boolean taken = game.getPlayers().stream().anyMatch(p -> p.getSeatPosition() == requestedSeat);
            if (taken) {
                throw new IllegalStateException("Seat " + (requestedSeat + 1) + " has just been taken. Pick another seat.");
            }
            seat = requestedSeat;
        } else {
            seat = game.findFreeSeat()
                    .orElseThrow(() -> new IllegalStateException("This table is full"));
        }

        Player player = new Player(trimmedName, startingChips);
        player.setSeatPosition(seat);
        player.setUserId(userId);
        player.setAvatarUrl(avatarFor(userId));
        game.seatPlayer(player);
        // The seat list lives on the player rows, so taking a seat would not otherwise
        // touch the table row or its version. Touching it is what makes two players
        // seated in the same seat at the same moment a conflict rather than a double booking.
        game.markSeatingChanged();

        // A player arriving mid-hand watches the rest of it from their seat and is dealt
        // in from the next hand. `folded` is how the engine skips them; `sittingOut` is
        // what stops the table presenting them as having folded a hand they never held.
        if (game.getTableStatus() == TableStatus.RUNNING) {
            player.setFolded(true);
            player.setSittingOut(true);
        }
        // A new player waits for the big blind to reach them, or posts one to play sooner
        // (see planPositions); a table that cannot otherwise deal takes them straight in.
        player.setWaitingForBigBlind(true);

        Game saved = gameRepository.save(game);
        // Counts as present from the moment they sit down, so a seat is never swept for
        // silence before its page has had a chance to check in for the first time.
        presenceService.touch(gameId, player.getId());
        recorder.record(() -> playerStatisticsService.startSession(trimmedName));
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
        rejectTournamentTable(game, "A tournament table is closed by its tournament");
        // The room's own tables are configuration, not clutter: removing one would only
        // have the next start-up make it again, empty, with its players gone.
        if (game.isLobbyTable()) {
            throw new IllegalStateException("This is one of the lobby's tables and cannot be removed");
        }
        // Never under a hand being played: the chips in it belong to the players at the table.
        if (game.isHandInProgress()) {
            throw new IllegalStateException("A hand is being played at this table: it can be removed between hands");
        }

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
        rejectTournamentTable(game,
                "You cannot leave a tournament table -- your chips stay in play until you are eliminated");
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
     * see them in.
     *
     * <p>A player who left while all in is still in that hand: they come back to it, and to
     * their seat as it is, with no new buy-in. Anyone else buys in again, as before, because
     * the stack they left with went with them. Either way the player is new to the table's
     * blinds again: they wait for the big blind or post one, so leaving and coming back
     * never skips a blind.
     */
    private Game reclaimSeat(Game game, Player seat, int startingChips) {
        game.markSeatingChanged();
        boolean handInProgress = game.getTableStatus() == TableStatus.RUNNING && !game.isFinished();
        boolean stillInHand = handInProgress && !seat.isFolded();
        seat.setLeaving(false);
        seat.setAway(false);
        seat.setRefillDeadline(null);
        seat.setAvatarUrl(avatarFor(seat.getUserId()));
        seat.setWaitingForBigBlind(true);
        if (stillInHand) {
            // All in when they left: the hand is still theirs, with everything in it.
            logger.info("{} came back to table {} while still in the hand", seat.getName(), game.getId());
        } else {
            seat.setChips(startingChips);
            seat.setPendingTopUp(0);
            seat.setBetAmount(0);
            seat.setHasActed(false);
            seat.setAllIn(false);
            seat.clearHand();
            // Same rule as any other arrival: mid-hand you watch from your seat and are
            // dealt in from the next one.
            seat.setFolded(handInProgress);
            seat.setSittingOut(handInProgress);
        }

        Game saved = gameRepository.save(game);
        presenceService.touch(game.getId(), seat.getId());
        recorder.record(() -> playerStatisticsService.startSession(seat.getName()));
        notificationService.broadcastGameUpdate(saved);

        logger.info("{} rejoined table {} in seat {}", seat.getName(), game.getId(), seat.getSeatPosition());
        return saved;
    }

    /** Takes a seat out of the list for good. Only safe between hands. */
    private void releaseSeat(Game game, Player player) {
        presenceService.forget(game.getId(), player.getId());
        game.unseatPlayer(player);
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
        // All in, a player has no decision left to make and nothing more to lose: their hand
        // stays live to the showdown, for every pot they put chips into, whether they left
        // or lost their connection. The seat goes once the hand is over.
        if (player.isAllIn()) {
            logger.info("{} left table {} while all in: the hand stays live", player.getName(), game.getId());
            return;
        }

        boolean wasTheirTurn = player.equals(game.getCurrentPlayer());
        player.setFolded(true);
        player.setHasActed(true);
        GamePhase street = game.getPhase();
        recorder.record(() -> handHistoryService.recordAction(game.getId(), player, PlayerAction.FOLD, 0, street));

        if (wasTheirTurn || game.getPlayersStillInHand().size() <= 1) {
            if (game.isStraddleOpen()) {
                // Walking away from a straddle decision declines it.
                closeStraddles(game, game.getCurrentPlayerIndex());
            } else {
                advanceGame(game);
            }
        }
    }

    /**
     * How many players this table could actually deal a hand to.
     *
     * <p>Seats on the way out do not count, and neither do busted stacks or players
     * sitting out. This is the
     * number the table's "at least two players" rule is about: not how many rows exist,
     * but how many people are there and able to play.
     */
    public int readyPlayerCount(Game game) {
        return (int) game.getPlayers().stream()
                .filter(Player::isDealable)
                .count();
    }

    /**
     * Clears out seats that are no longer playing: players who left, and busted stacks
     * that are not being held for a refill.
     *
     * <p>Only ever called between hands. Doing this while a hand is live would shift every
     * index the hand is keeping -- whose turn it is, where the button sits -- onto the
     * wrong seat.
     */
    private void removeDepartedSeats(Game game) {
        game.getPlayers().removeIf(p -> {
            // A busted seat with a refill deadline is held for its player until the
            // deadline passes; the table clock gives it up then.
            boolean departed = p.isLeaving() || (p.getChips() <= 0 && p.getRefillDeadline() == null);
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
        rejectTournamentTable(game, "A tournament deals its own tables");
        return dealNextHand(game);
    }

    /** Deals a hand at a table that is between hands. Shared by cash and tournament tables. */
    private Game dealNextHand(Game game) {
        UUID gameId = game.getId();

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
        // button and hand number. Whether a hand has been dealt here is the hand number's
        // to say, not `isFinished`: the table clock clears a finished hand off a table
        // left with one player, and keyed on that flag the next deal was taken for the
        // table's first -- the same hand number again and the button left where it was,
        // which every client reads as the old hand still being played.
        boolean firstHand = !game.hasDealtAHand();
        if (!firstHand) {
            game.resetForNewHand();
        } else {
            game.getPlayers().forEach(p -> {
                p.setFolded(false);
                p.setSittingOut(false);
            });
            game.setHandNumber(1);
        }

        Positions positions = planPositions(game, firstHand);
        recordMissedBlinds(game, positions);

        // Seats not dealt in -- nothing to play, sitting out, or waiting for the big blind --
        // watch this hand.
        game.getPlayers().stream()
                .filter(p -> !positions.dealtIn().contains(p))
                .forEach(p -> {
                    p.setFolded(true);
                    p.setSittingOut(true);
                });

        Deck deck = new Deck();
        snapshotHandStartChips(game);
        dealHoleCards(game, deck);
        game.setDeck(deck.getCards());
        Player bigBlind = postBlinds(game, positions);
        game.setPhase(GamePhase.PRE_FLOP);
        game.setTableStatus(TableStatus.RUNNING);
        // Before anybody bets, the seat after the big blind may straddle.
        Player straddler = bigBlind == null ? null : nextStraddler(game, bigBlind);
        if (straddler != null) {
            offerStraddle(game, straddler);
        }

        Game saved = gameRepository.save(game);
        // Taken now, as the hand was dealt: a hand the blinds decide is over before it is recorded.
        HandHistory dealt = new HandHistory(saved);
        dealt.recordPosts(saved);
        recorder.record(() -> handHistoryService.startRecording(dealt));

        // The blinds can leave nobody with a decision to make -- everyone all in, or the
        // one player who is not already matching the bet. Waiting for an action that
        // cannot come would freeze the table, since the clock never acts for an all-in
        // seat; the board is run out instead.
        if (!saved.isStraddleOpen() && nobodyLeftToAct(saved)) {
            startRunout(saved);
            saved = gameRepository.save(saved);
        }

        notificationService.broadcastGameUpdate(saved);
        metricsService.incrementGamesCreated();
        metricsService.setActivePlayers(saved.getPlayers().size());

        logger.info("Dealt hand {} at table {} with {} players",
                saved.getHandNumber(), gameId, saved.getPlayers().size());
        return saved;
    }

    /** Only the seat on the clock may act: never out of turn, and never with nobody on it. */
    private void validatePlayerTurn(Game game, UUID playerId) {
        Player currentPlayer = game.getCurrentPlayer();
        if (currentPlayer == null || !currentPlayer.getId().equals(playerId)) {
            throw new IllegalStateException("It is not this player's turn");
        }
    }

    /**
     * Cash tables: a seat the clock has had to act for this many times in a row is sat out
     * from the next hand, rather than holding up every hand for its full turn. Zero turns it
     * off. Tournament seats are never sat out (TDA rule 30); they get a shorter clock instead.
     */
    private int timeoutsBeforeSitOut;

    @Value("${app.table.timeouts-before-sit-out:2}")
    public void setTimeoutsBeforeSitOut(int timeoutsBeforeSitOut) {
        this.timeoutsBeforeSitOut = timeoutsBeforeSitOut;
    }

    private void sitOutAfterRepeatedTimeouts(Game game, Player player) {
        if (game.isTournamentTable() || timeoutsBeforeSitOut <= 0 || player.isAway()) {
            return;
        }
        if (player.getConsecutiveTimeouts() >= timeoutsBeforeSitOut) {
            // Takes effect from the next deal; this hand plays out (the clock checks or folds).
            player.setAway(true);
            logger.info("{} timed out {} times in a row at table {}: sitting out from the next hand",
                    player.getName(), player.getConsecutiveTimeouts(), game.getId());
        }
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
                if (player.getChips() > 0 && !player.isFolded()) {
                    player.addCardToHand(deck.drawCard());
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Button, blinds and who is dealt in
    //
    // Cash tables follow the usual online rules: the button moves one active player round
    // each hand, the small and big blinds follow it, and a player who has just sat down (or
    // rejoined, or come back owing blinds they missed while sitting out) is not dealt in until
    // the big blind reaches them -- unless they choose to post a big blind now. So the blinds
    // cannot be dodged by leaving before your big blind and coming back after it, nor by
    // moving seats. A table with fewer than two active players deals everybody in, which is
    // how a new table gets going. Tournament seats never wait: everyone is always dealt in.
    // ------------------------------------------------------------------

    /**
     * Who is dealt into the hand about to start, and who has the button and the blinds.
     *
     * @param postingNow waiting players who chose to post and are dealt in away from the
     *                   blinds: each posts a big blind (live), plus a dead small blind if they
     *                   missed one
     */
    record Positions(Player button, Player smallBlind, Player bigBlind, List<Player> dealtIn, List<Player> postingNow,
                     int buttonSeat, int smallBlindSeat, boolean deadButton) {
    }

    /**
     * How the first button is drawn: an index into the players dealt into a table's first
     * hand. At random, as a card draw for the button would be, unless a test fixes it.
     */
    private java.util.function.IntUnaryOperator firstButton = n -> BUTTON_DRAW.nextInt(n);

    private static final java.security.SecureRandom BUTTON_DRAW = new java.security.SecureRandom();

    /** For tests: how the first button is drawn, given the number of players to draw from. */
    public void setFirstButton(java.util.function.IntUnaryOperator firstButton) {
        this.firstButton = firstButton;
    }

    private Positions planPositions(Game game, boolean firstHand) {
        if (game.isTournamentTable()) {
            return planTournamentPositions(game, firstHand);
        }
        List<Player> candidates = game.getPlayers().stream().filter(Player::isDealable).toList();
        boolean cash = !game.isTournamentTable();
        List<Player> waiting = new ArrayList<>(cash
                ? candidates.stream().filter(p -> p.isWaitingForBigBlind() && !p.isPostBlindNow()).toList()
                : List.of());
        List<Player> active = new ArrayList<>(candidates.stream().filter(p -> !waiting.contains(p)).toList());
        if (firstHand || active.size() < 2) {
            // Nobody to wait behind: everyone able to play is dealt in, with nothing to post.
            candidates.forEach(Player::clearBlindObligations);
            active.clear();
            active.addAll(candidates);
            waiting.clear();
        }

        // A player posting their way in is dealt in where they sit, but takes neither the
        // button nor the small blind on the way in.
        List<Player> rotation = active.stream().filter(p -> !p.isPostBlindNow()).toList();
        if (rotation.size() < 2) {
            rotation = active;
        }
        Player button = firstHand
                ? rotation.get(Math.floorMod(firstButton.applyAsInt(rotation.size()), rotation.size()))
                : nextAfterSeat(rotation, game.getButtonSeatPosition());
        Player smallBlind = nextAfterSeat(rotation, button.getSeatPosition());
        // The big blind is the next seat after the small blind among everyone able to play:
        // a player waiting for the big blind who sits there is dealt in, as the big blind.
        List<Player> inLine = candidates.stream().filter(p -> active.contains(p) || waiting.contains(p)).toList();
        Player bigBlind = nextAfterSeat(inLine, smallBlind.getSeatPosition());

        List<Player> dealtIn = new ArrayList<>(active);
        if (waiting.contains(bigBlind)) {
            dealtIn.add(bigBlind);
            dealtIn.sort(Comparator.comparingInt(Player::getSeatPosition));
        }
        if (dealtIn.size() == 2) {
            // Heads-up the button posts the small blind and the other player the big.
            smallBlind = button;
            Player buttonPlayer = button;
            bigBlind = dealtIn.stream().filter(p -> p != buttonPlayer).findFirst().orElseThrow();
        } else if (bigBlind == button) {
            // Two active players and nobody waiting in between: also heads-up.
            smallBlind = button;
            bigBlind = nextAfterSeat(active, button.getSeatPosition());
        }
        Player sb = smallBlind;
        Player bb = bigBlind;
        List<Player> postingNow = dealtIn.stream()
                .filter(p -> p.isPostBlindNow() && p != sb && p != bb)
                .toList();
        return new Positions(button, smallBlind, bigBlind, dealtIn, postingNow,
                button.getSeatPosition(), smallBlind.getSeatPosition(), false);
    }

    // ------------------------------------------------------------------
    // Tournament tables: the dead button
    //
    // A tournament table follows the TDA's dead-button rule, so that nobody skips a big
    // blind or pays one twice when players bust or move. The big blind moves on to the next
    // player after last hand's big blind, every hand. The small blind is posted from last
    // hand's big blind's seat -- if that player has gone, nobody posts it (a dead small
    // blind). The button is last hand's small blind's seat, occupied or not (an empty seat
    // is a dead button: the player before it is dealt to as the dealer, and acts last).
    //
    // Heads-up the button posts the small blind and acts first before the flop; when play
    // becomes heads-up the button is placed so that nobody posts the big blind twice running.
    //
    // A player who has sat down at the table since its last hand (moved there, or a late
    // entry) is dealt in at once -- unless their seat is the small blind or the button this
    // hand, positions nobody may come in on: they sit that hand out.
    // ------------------------------------------------------------------

    private Positions planTournamentPositions(Game game, boolean firstHand) {
        List<Player> live = game.getPlayers().stream()
                .filter(Player::isDealable)
                .sorted(Comparator.comparingInt(Player::getSeatPosition))
                .toList();
        int lastBig = game.getLastBigBlindSeat();

        if (firstHand || lastBig < 0) {
            // A new table: the button is drawn for.
            Player button = live.get(Math.floorMod(firstButton.applyAsInt(live.size()), live.size()));
            if (live.size() == 2) {
                Player other = otherOf(live, button);
                return dealt(live, button, button, other, button.getSeatPosition(), button.getSeatPosition(), false);
            }
            Player sb = nextAfterSeat(live, button.getSeatPosition());
            Player bb = nextAfterSeat(live, sb.getSeatPosition());
            return dealt(live, button, sb, bb, button.getSeatPosition(), sb.getSeatPosition(), false);
        }

        if (live.size() == 2) {
            return headsUp(live, lastBig);
        }

        Player bb = nextAfterSeat(live, lastBig);
        int smallBlindSeat = lastBig;
        int buttonSeat = game.getLastSmallBlindSeat() >= 0 ? game.getLastSmallBlindSeat() : game.getButtonSeatPosition();
        Player sb = seatedAt(live, smallBlindSeat);
        Player buttonPlayer = seatedAt(live, buttonSeat);

        List<Player> dealtIn = new ArrayList<>(live);
        if (sb != null && sb.isNewToTable() && sb != bb) {
            dealtIn.remove(sb);
            sb = null;
        }
        if (buttonPlayer != null && buttonPlayer.isNewToTable() && buttonPlayer != bb) {
            dealtIn.remove(buttonPlayer);
            buttonPlayer = null;
        }
        if (dealtIn.size() < 2) {
            // Not enough left to deal without the newcomers: deal everybody.
            dealtIn = new ArrayList<>(live);
            sb = seatedAt(live, smallBlindSeat);
            buttonPlayer = seatedAt(live, buttonSeat);
        }
        if (dealtIn.size() == 2) {
            return headsUp(dealtIn, lastBig);
        }
        // The dealer for the order of play: the button, or the player before an empty button seat.
        Player dealer = buttonPlayer != null ? buttonPlayer : playerBeforeSeat(dealtIn, buttonSeat);
        return dealt(dealtIn, dealer, sb, bb, buttonSeat, smallBlindSeat, buttonPlayer == null);
    }

    /** Two players: the button posts the small blind, and last hand's big blind does not post it again. */
    private Positions headsUp(List<Player> two, int lastBig) {
        Player lastBigPlayer = seatedAt(two, lastBig);
        Player bb = lastBigPlayer != null ? otherOf(two, lastBigPlayer) : nextAfterSeat(two, lastBig);
        Player button = otherOf(two, bb);
        return dealt(two, button, button, bb, button.getSeatPosition(), button.getSeatPosition(), false);
    }

    private static Positions dealt(List<Player> dealtIn, Player dealer, Player sb, Player bb,
                                   int buttonSeat, int smallBlindSeat, boolean deadButton) {
        dealtIn.forEach(p -> p.setNewToTable(false));
        return new Positions(dealer, sb, bb, List.copyOf(dealtIn), List.of(), buttonSeat, smallBlindSeat, deadButton);
    }

    private static Player otherOf(List<Player> two, Player one) {
        return two.stream().filter(p -> p != one).findFirst().orElseThrow();
    }

    private static Player seatedAt(List<Player> players, int seat) {
        return players.stream().filter(p -> p.getSeatPosition() == seat).findFirst().orElse(null);
    }

    /** The last player (in seat order) before {@code seat}, round the table. */
    private static Player playerBeforeSeat(List<Player> players, int seat) {
        Player before = null;
        for (Player p : players) {
            if (p.getSeatPosition() < seat) {
                before = p;
            }
        }
        return before != null ? before : players.get(players.size() - 1);
    }

    /** The first player in {@code players} (in seat order) sitting after {@code seat}, round the table. */
    private static Player nextAfterSeat(List<Player> players, int seat) {
        return players.stream()
                .filter(p -> p.getSeatPosition() > seat)
                .findFirst()
                .orElse(players.get(0));
    }

    /**
     * Cash tables: a seat sitting out that the small or big blind passed over since the last
     * hand has missed it, and owes it when it comes back (or waits for the big blind).
     */
    private void recordMissedBlinds(Game game, Positions positions) {
        if (game.isTournamentTable()) {
            return;
        }
        int lastSmall = game.getLastSmallBlindSeat();
        int lastBig = game.getLastBigBlindSeat();
        for (Player p : game.getPlayers()) {
            if (!p.isAway() || p.isLeaving()) {
                continue;
            }
            int seat = p.getSeatPosition();
            if (lastBig >= 0 && passedOver(lastBig, positions.bigBlind().getSeatPosition(), seat)) {
                p.setMissedBigBlind(true);
            }
            if (lastSmall >= 0 && passedOver(lastSmall, positions.smallBlind().getSeatPosition(), seat)) {
                p.setMissedSmallBlind(true);
            }
        }
    }

    /** Whether moving clockwise from seat {@code from} to seat {@code to} passes over {@code seat}. */
    private static boolean passedOver(int from, int to, int seat) {
        if (from == to) {
            return false;
        }
        return from < to ? seat > from && seat < to : seat > from || seat < to;
    }

    /**
     * Posts the blinds the plan says, then the posts of players dealt in early, and gives the
     * action to the first seat after the big blind; returns the big blind.
     */
    private Player postBlinds(Game game, Positions positions) {
        List<Player> dealtIn = positions.dealtIn();
        Player sbPlayer = positions.smallBlind();
        Player bbPlayer = positions.bigBlind();
        List<Player> players = game.getPlayers();
        game.setDealerPosition(players.indexOf(positions.button()));
        game.setButtonSeatPosition(positions.buttonSeat());
        game.setDeadButton(positions.deadButton());
        game.setLastSmallBlindSeat(positions.smallBlindSeat());
        game.setLastBigBlindSeat(bbPlayer.getSeatPosition());

        // Post small blind - player posts what they can (may be all-in). A tournament's dead
        // small blind (last hand's big blind has gone) is not posted at all.
        int sbAmount = 0;
        if (sbPlayer != null) {
            sbAmount = sbPlayer.placeBet(Math.min(game.getSmallBlind(), sbPlayer.getChips()));
            game.setCurrentPot(game.getCurrentPot() + sbAmount);
            sbPlayer.clearBlindObligations();
        }

        // Post big blind - player posts what they can (may be all-in)
        int bbAmount = bbPlayer.placeBet(Math.min(game.getBigBlind(), bbPlayer.getChips()));
        game.setCurrentPot(game.getCurrentPot() + bbAmount);
        bbPlayer.clearBlindObligations();

        // Big blind ante: the big blind pays one ante for the whole table, after the blind
        // itself (TDA: big-blind-first, so a short big blind covers the blind before the
        // ante). It is dead money -- in the pot, but no part of anybody's bet -- which is
        // why it is not added to the big blind's bet amount.
        int anteAmount = Math.min(game.getAnte(), bbPlayer.getChips());
        if (anteAmount > 0) {
            bbPlayer.setChips(bbPlayer.getChips() - anteAmount);
            game.setCurrentPot(game.getCurrentPot() + anteAmount);
            if (bbPlayer.getChips() == 0) {
                bbPlayer.setAllIn(true);
            }
        }

        // Players dealt in early: a big blind, live -- it counts towards their bet, as the
        // big blind's does -- and a missed small blind, dead.
        for (Player poster : positions.postingNow()) {
            int dead = poster.isMissedSmallBlind() ? Math.min(game.getSmallBlind(), poster.getChips()) : 0;
            if (dead > 0) {
                poster.setChips(poster.getChips() - dead);
                game.setCurrentPot(game.getCurrentPot() + dead);
            }
            if (poster.getChips() > 0) {
                int live = poster.placeBet(Math.min(game.getBigBlind(), poster.getChips()));
                game.setCurrentPot(game.getCurrentPot() + live);
            } else {
                poster.setAllIn(true);
            }
            poster.clearBlindObligations();
            logger.info("{} posted {} live{} to be dealt in", poster.getName(), poster.getBetAmount(),
                    dead > 0 ? " and " + dead + " dead" : "");
        }

        // The bet to call is the full big blind, even when the big blind could not post it all.
        int highestPost = dealtIn.stream().mapToInt(Player::getBetAmount).max().orElse(0);
        game.setCurrentBet(Math.max(highestPost, game.getBigBlind()));
        game.setLastRaiseAmount(game.getBigBlind());
        game.setMinRaiseAmount(game.getBigBlind());

        // Heads-up the small blind (the button) acts first; otherwise the seat after the big
        // blind. A blind can put a short stack all in, and an all-in player has nothing to
        // decide: the action starts with the first player after them who can still act.
        Player first = dealtIn.size() == 2 ? sbPlayer : nextAfterSeat(dealtIn, bbPlayer.getSeatPosition());
        for (int i = 0; i < dealtIn.size() && !first.canAct(); i++) {
            first = nextAfterSeat(dealtIn, first.getSeatPosition());
        }
        giveTurnTo(game, players.indexOf(first));

        logger.debug("Blinds posted: {} (SB: {}), {} (BB: {})",
                sbPlayer == null ? "dead small blind" : sbPlayer.getName(), sbAmount, bbPlayer.getName(), bbAmount);
        return bbPlayer;
    }

    // ------------------------------------------------------------------
    // Straddles
    //
    // At a cash table, once the blinds are in, the seat after the big blind may straddle:
    // put in a blind raise of twice the big blind before anybody bets. The seat after a
    // straddler may straddle again, twice the last, and so on round the table until a seat
    // declines or the next one already has chips in (the blinds). Each seat has
    // Game.STRADDLE_SECONDS to decide, and running out of time declines. The betting then
    // starts with the seat after the last straddler, who acts last before the flop, as the
    // big blind would have. Straddles are blind: nobody sees their own cards until the
    // straddles are settled.
    // ------------------------------------------------------------------

    /**
     * Straddles, or declines to, for the seat being offered one.
     *
     * @param straddle true to straddle; false declines, which ends the straddles
     */
    @CacheEvict(value = "games", key = "#gameId")
    public Game decideStraddle(UUID gameId, UUID playerId, boolean straddle) {
        Game game = findGameById(gameId);
        Player player = findPlayerInGame(game, playerId);
        if (!game.isStraddleOpen() || game.getTableStatus() != TableStatus.RUNNING || game.isFinished()) {
            throw new IllegalStateException("There is no straddle to decide");
        }
        if (!player.equals(game.getCurrentPlayer())) {
            throw new IllegalStateException("It is not your turn to straddle");
        }

        if (!straddle) {
            logger.debug("{} declined to straddle at table {}", player.getName(), gameId);
            closeStraddles(game, game.getCurrentPlayerIndex());
            Game saved = gameRepository.save(game);
            notificationService.broadcastGameUpdate(saved);
            return saved;
        }

        int posted = postStraddle(game, player);
        Game saved = gameRepository.save(game);
        notificationService.broadcastPlayerAction(saved, player, "STRADDLE", posted);
        return saved;
    }

    /**
     * Declines the straddle on offer for a seat whose time to decide ran out. Called by the
     * table clock; does nothing at a table with no straddle on offer.
     */
    @CacheEvict(value = "games", key = "#gameId")
    public Game straddleTimedOut(UUID gameId) {
        Game game = findGameById(gameId);
        if (!game.isStraddleOpen()) {
            return game;
        }
        Player current = game.getCurrentPlayer();
        logger.info("Straddle clock expired for {} at table {}: declined",
                current == null ? "nobody" : current.getName(), gameId);
        closeStraddles(game, game.getCurrentPlayerIndex());

        Game saved = gameRepository.save(game);
        notificationService.broadcastGameUpdate(saved);
        return saved;
    }

    /**
     * The seat that may straddle after {@code lastPoster} -- the big blind, or the last
     * straddler -- or null when none may.
     *
     * <p>Only the very next seat dealt in: one that declines ends the straddles, so nobody
     * further round is asked. And never a seat that already has chips in, which is where
     * the straddles stop: they go round as far as the button and never reach the blinds,
     * and heads-up there is no seat between the blinds to straddle at all. The seat needs
     * more chips than the straddle, so straddling never puts anybody all in before they
     * have seen their cards, and somebody else has to be able to bet against it.
     */
    private Player nextStraddler(Game game, Player lastPoster) {
        if (!straddles || game.isTournamentTable()) {
            return null;
        }
        if (game.getPlayers().stream().filter(Player::canAct).count() < 2) {
            return null;
        }
        List<Player> players = game.getPlayers();
        int from = players.indexOf(lastPoster);
        for (int i = 1; i < players.size(); i++) {
            Player next = players.get(Math.floorMod(from + i, players.size()));
            if (next.isFolded()) {
                continue; // not dealt into this hand
            }
            if (next.getBetAmount() > 0 || !next.canAct()) {
                return null;
            }
            return next.getChips() > game.straddleAmount() ? next : null;
        }
        return null;
    }

    /** Puts a straddle to a seat, on the straddle's clock rather than a betting turn's. */
    private void offerStraddle(Game game, Player player) {
        game.setStraddleOpen(true);
        game.nextActionSequence();
        game.setCurrentPlayerIndex(game.getPlayers().indexOf(player));
        game.setTurnEndsAt(Instant.now().plusSeconds(Game.STRADDLE_SECONDS));
    }

    /**
     * Posts a straddle: the seat's bet goes to twice the bet, and the least a raise can be
     * becomes the straddle, which plays as the big blind would -- the first raise over a
     * straddle of 40 is to 80. The straddler has not acted yet, which gives them the last
     * word before the flop. Then the next seat is offered a straddle, or the betting starts.
     *
     * @return the chips put in
     */
    private int postStraddle(Game game, Player player) {
        int amount = game.straddleAmount();
        int toPut = amount - player.getBetAmount();
        if (player.getChips() <= toPut) {
            throw new IllegalStateException("You need more than " + amount + " chips to straddle");
        }
        int posted = player.placeBet(toPut);
        game.setCurrentPot(game.getCurrentPot() + posted);
        game.setCurrentBet(player.getBetAmount());
        game.setLastRaiseAmount(amount);
        game.setMinRaiseAmount(amount);
        player.setHasActed(false);
        recorder.record(() -> handHistoryService.recordStraddle(game.getId(), player, posted));
        logger.debug("{} straddled to {} at table {}", player.getName(), amount, game.getId());

        Player next = nextStraddler(game, player);
        if (next != null) {
            offerStraddle(game, next);
        } else {
            closeStraddles(game, game.getPlayers().indexOf(player) + 1);
        }
        return posted;
    }

    /**
     * Ends the straddles and starts the betting with the first seat from {@code from} that
     * can act: the seat that declined, or the one after the last straddler. From here
     * everybody can see their own cards.
     */
    private void closeStraddles(Game game, int from) {
        game.setStraddleOpen(false);
        if (game.getPlayersStillInHand().size() <= 1) {
            advanceGame(game);
            return;
        }
        if (nobodyLeftToAct(game)) {
            startRunout(game);
            return;
        }
        List<Player> players = game.getPlayers();
        for (int i = 0; i < players.size(); i++) {
            int index = Math.floorMod(from + i, players.size());
            if (players.get(index).canAct()) {
                giveTurnTo(game, index);
                return;
            }
        }
        clearTurnClock(game);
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

    /**
     * Opens the betting on a street. A bet is at least the big blind, unless it is everything
     * the player has: an all-in for less is allowed, but it is not a full bet, so the least the
     * next raise can be is that all-in plus the big blind, and a seat that has already checked
     * may only call it or fold (see {@link #raiseTo}).
     */
    private int handleBet(Game game, Player player, int amount) {
        if (game.getCurrentBet() > 0) {
            throw new IllegalStateException("Cannot bet when there's already a bet. Use raise.");
        }
        int stack = player.getChips();
        if (stack <= 0) {
            throw new IllegalStateException("You have no chips to bet");
        }
        if (amount <= 0 || (amount < game.getBigBlind() && amount < stack)) {
            throw new IllegalArgumentException("Bet must be at least the big blind");
        }

        int put = player.placeBet(Math.min(amount, stack));
        game.setCurrentPot(game.getCurrentPot() + put);
        raiseTo(game, player, player.getBetAmount());
        logger.debug("Player {} bet {}", player.getName(), put);
        return put;
    }

    /**
     * A raise, to {@code totalAmount} in all for this round.
     *
     * <p>Only a seat {@link Game#mayRaise allowed to raise}: one that has already acted, and has
     * seen the bet go up by less than a full raise since, may call or fold but not raise. A
     * raise is at least the last full raise on top of the bet; a seat that cannot afford that
     * may still go all in for less. Asking for more than the stack is all in.
     */
    private int handleRaise(Game game, Player player, int totalAmount) {
        if (player.getChips() <= 0) {
            throw new IllegalStateException("You have no chips to raise with");
        }
        int available = player.getChips() + player.getBetAmount();
        if (!game.mayRaise(player)) {
            if (available > game.getCurrentBet()) {
                throw new IllegalStateException("The betting has not been reopened to you: you may call or fold");
            }
            // Not even the call is covered: all in for less, which is a call.
            return handleCall(game, player);
        }

        int minRaiseTotal = game.minRaiseTo();
        if (totalAmount < minRaiseTotal && available >= minRaiseTotal) {
            throw new IllegalArgumentException("Raise must be to at least " + minRaiseTotal);
        }
        // More than the stack, or a minimum raise the stack cannot reach: all in.
        int target = totalAmount >= available || totalAmount < minRaiseTotal ? available : totalAmount;
        int put = player.placeBet(target - player.getBetAmount());
        game.setCurrentPot(game.getCurrentPot() + put);
        raiseTo(game, player, player.getBetAmount());
        logger.debug("Player {} raised to {}", player.getName(), player.getBetAmount());
        return put;
    }

    /**
     * All in. Short of the call it is a call for less; above the bet it is a raise, which only a
     * seat {@link Game#mayRaise allowed to raise} may make -- a seat that may only call or fold
     * cannot shove over a bet it is not allowed to raise.
     */
    private int handleAllIn(Game game, Player player) {
        int stack = player.getChips();
        if (stack <= 0) {
            throw new IllegalStateException("You have no chips left");
        }
        if (stack + player.getBetAmount() > game.getCurrentBet() && !game.mayRaise(player)) {
            throw new IllegalStateException("The betting has not been reopened to you: you may call or fold");
        }
        logger.info("Player {} going ALL-IN with {} chips", player.getName(), stack);
        int put = player.placeBet(stack);
        game.setCurrentPot(game.getCurrentPot() + put);
        raiseTo(game, player, player.getBetAmount());
        return put;
    }

    /**
     * The bet goes up to {@code newBet} through this seat's bet, raise or all-in. Does nothing
     * when it does not go up (an all-in call).
     *
     * <p>An increase of at least the last full raise -- which is never less than the big blind
     * -- is a full raise and becomes the new least raise. A smaller one, only ever an all-in, is
     * short: it leaves the least raise where it was, so the next raise must be a full one on
     * top of it, and it does not by itself give seats that have already acted the right to
     * raise again ({@link Game#mayRaise}). Either way everybody else must answer it.
     */
    private void raiseTo(Game game, Player player, int newBet) {
        int increase = newBet - game.getCurrentBet();
        if (increase <= 0) {
            return;
        }
        game.setCurrentBet(newBet);
        game.setLastRaiseAmount(increase);
        if (increase >= game.getMinRaiseAmount()) {
            game.setMinRaiseAmount(increase);
        }
        game.setLastAggressorId(player.getId());
        resetActedFlags(game, player);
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

        // Nobody has a betting decision left: the hands go face up, and the rest of the
        // board is run out a street at a time.
        boolean bettingIsOver = game.getPlayers().stream().filter(Player::canAct).count() <= 1
                && game.getPlayersStillInHand().size() >= 2;
        if (bettingIsOver && game.getPhase() != GamePhase.RIVER) {
            startRunout(game);
            return;
        }
        if (bettingIsOver) {
            game.setCardsExposed(true);
        }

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

        if (canAct.size() <= 1 && game.getPlayersStillInHand().size() >= 2) {
            startRunout(game);
        }
    }

    /**
     * Turns the remaining hands face up and deals the rest of the board without any more
     * betting, for when nobody left in the hand has a decision to make.
     *
     * <p>With a pause configured the board comes out a street at a time, dealt by the
     * table clock through {@link #advanceRunout}; otherwise it is dealt here and now.
     * Nobody is on the clock meanwhile.
     */
    private void startRunout(Game game) {
        game.nextActionSequence();
        returnUnmatched(game, new StringBuilder());
        game.setCardsExposed(true);
        clearTurnClock(game);
        game.setCurrentPlayerIndex(-1);

        if (runoutStepMillis <= 0) {
            while (game.getPhase() != GamePhase.SHOWDOWN) {
                autoAdvancePhase(game);
            }
            return;
        }
        game.setRunoutNextAt(Instant.now().plusMillis(runoutStepMillis));
    }

    /**
     * Deals the next street of an all-in runout once its pause is over, and settles the
     * hand after the river. Called by the table clock; does nothing before the pause is up.
     */
    @CacheEvict(value = "games", key = "#gameId")
    public Game advanceRunout(UUID gameId) {
        Game game = findGameById(gameId);
        Instant due = game.getRunoutNextAt();
        if (due == null || Instant.now().isBefore(due)) {
            return game;
        }

        autoAdvancePhase(game);
        game.setRunoutNextAt(game.getPhase() == GamePhase.SHOWDOWN
                ? null
                : Instant.now().plusMillis(runoutStepMillis));

        Game saved = gameRepository.save(game);
        notificationService.broadcastGameUpdate(saved);
        return saved;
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

    /** Settles a hand that reached a showdown. See {@link #settle}. */
    public ShowdownResult resolveShowdown(Game game) {
        logger.info("Resolving showdown for game {}", game.getId());
        return settle(game);
    }

    /**
     * Settles the hand: the one way every hand is paid, whether it reached a showdown or
     * everybody else folded.
     *
     * <ol>
     *   <li>Chips nobody matched go back to whoever put them in ({@link Pots#unmatched}).</li>
     *   <li>The rest divides into a main pot and side pots ({@link Pots#settle}): folded seats'
     *       chips are in them, but only seats still in the hand can win them.</li>
     *   <li>A pot with one eligible seat goes to it without a card being looked at; otherwise
     *       to the best hand among the eligible seats, split evenly between tied hands, with
     *       odd chips one each to the winners nearest the button's left (TDA rule 20).</li>
     * </ol>
     *
     * <p>Runs once per hand. A settled hand is finished, and settling it again does nothing, so
     * a retried or duplicated request can never pay anybody twice; the table row's version
     * stops two settlements racing from different requests. Every chip that was in the hand
     * leaves it exactly once: given back, or paid out of a pot.
     */
    private ShowdownResult settle(Game game) {
        if (game.isFinished()) {
            logger.warn("Hand {} at table {} is already settled; not paying it again",
                    game.getHandNumber(), game.getId());
            return new ShowdownResult(List.of(), 0, "Already settled");
        }

        StringBuilder log = new StringBuilder();
        returnUnmatched(game, log);

        List<Player> stillIn = game.getPlayersStillInHand();
        boolean contested = stillIn.size() >= 2;
        Map<Player, Integer> won = new LinkedHashMap<>();
        Map<Player, HandRanking> hands = new HashMap<>();
        List<PotShare> shares = new ArrayList<>();
        List<Pots.Pot> pots = Pots.settle(game);
        int paidOut = 0;

        for (int i = 0; i < pots.size(); i++) {
            Pots.Pot pot = pots.get(i);
            List<Player> eligible = stillIn.stream().filter(p -> pot.eligible().contains(p.getId())).toList();
            if (eligible.isEmpty()) {
                // Pots.settle only makes pots someone still in the hand can win.
                throw new IllegalStateException("Pot " + (i + 1) + " of " + pot.amount() + " has nobody to win it");
            }
            List<Player> winners = eligible;
            if (eligible.size() > 1) {
                Map<Player, HandRanking> rankings = evaluateHands(eligible, game.getCommunityCards());
                hands.putAll(rankings);
                winners = findBestHands(rankings);
                if (winners.isEmpty()) {
                    // A showdown always has seven cards to a hand, so this cannot be reached;
                    // a pot is still never left unpaid.
                    logger.error("No hand could be evaluated for pot {} at table {}; sharing it", i + 1, game.getId());
                    winners = eligible;
                }
            }
            winners = orderFromLeftOfButton(game, winners);

            int each = pot.amount() / winners.size();
            int odd = pot.amount() % winners.size();
            Map<UUID, Integer> paid = new HashMap<>();
            for (int w = 0; w < winners.size(); w++) {
                Player winner = winners.get(w);
                int amount = each + (w < odd ? 1 : 0);
                winner.addWinnings(amount);
                won.merge(winner, amount, Integer::sum);
                paid.put(winner.getId(), amount);
            }
            for (Player p : eligible) {
                shares.add(new PotShare(i, pot.amount(), p.getId(), paid.getOrDefault(p.getId(), 0)));
            }
            paidOut += pot.amount();
            log.append(String.format("%s %d, eligible %s -> %s. ", i == 0 ? "Main pot" : "Side pot " + i,
                    pot.amount(), names(eligible),
                    winners.stream().map(w -> w.getName() + " " + paid.get(w.getId()))
                            .collect(Collectors.joining(", "))));
        }

        game.getPotShares().clear();
        game.getPotShares().addAll(shares);
        game.setCurrentPot(0);
        // Every chip in front of a seat has now been given back or paid out.
        game.getPlayers().forEach(p -> p.setBetAmount(0));
        game.setPhase(GamePhase.SHOWDOWN);
        game.setFinished(true);
        game.setHandEndedAt(Instant.now());
        game.nextActionSequence();

        String folded = "All opponents folded";
        List<WinnerInfo> allWinners = new ArrayList<>();
        won.forEach((winner, amount) -> allWinners.add(new WinnerInfo(
                winner.getId(),
                winner.getName(),
                amount,
                contested && hands.containsKey(winner) ? hands.get(winner).getDescription() : folded,
                new ArrayList<>(winner.getHand()))));

        if (contested && !game.isTournamentTable()) {
            // Once a hand for each player, however many pots it was split into. Cash tables
            // only: tournament chips stay out of the cash statistics.
            for (Player player : stillIn) {
                boolean isWinner = won.containsKey(player);
                boolean allIn = player.isAllIn();
                recorder.record(() -> {
                    playerStatisticsService.recordShowdown(player.getName(), isWinner);
                    if (allIn) {
                        playerStatisticsService.recordAllInResult(player.getName(), isWinner);
                    }
                });
            }
        }
        recordHandResult(game, won);
        releaseTableForNextHand(game);

        WinnerInfo mainWinner = allWinners.stream()
                .max(Comparator.comparingInt(WinnerInfo::getAmountWon))
                .orElse(null);
        game.getWinnerIds().clear();
        if (mainWinner != null) {
            game.setWinnerName(mainWinner.getPlayerName());
            game.setWinningHandDescription(contested ? mainWinner.getHandDescription() : folded);
            game.setWinningAmount(mainWinner.getAmountWon());
            allWinners.forEach(w -> game.getWinnerIds().add(w.getPlayerId()));
        }

        ShowdownResult result = new ShowdownResult(allWinners, paidOut, buildWinMessage(allWinners));
        // Before the record is finished: finishing it saves it and closes it.
        String settlement = log.toString().trim();
        UUID gameId = game.getId();
        recorder.record(() -> handHistoryService.recordSettlement(gameId, settlement));
        logger.info("Settled hand {} at table {}: {}", game.getHandNumber(), gameId, settlement);
        if (mainWinner != null) {
            finishRecording(game, mainWinner.getPlayerName(), game.getWinningHandDescription(), paidOut);
        }

        if (contested) {
            notificationService.broadcastShowdown(game, result);
        }
        return result;
    }

    private static String names(List<Player> players) {
        return players.stream().map(Player::getName).collect(Collectors.joining(", ", "[", "]"));
    }

    /**
     * Gives back the chips nobody matched ({@link Pots#unmatched}): the part of a bet nobody
     * called, and the bet of a seat that left with nobody calling it. A seat only risks what
     * was matched; left in, the rest would be paid to somebody who never put up as much.
     */
    private void returnUnmatched(Game game, StringBuilder log) {
        GamePhase street = game.getPhase();
        for (Map.Entry<Player, Integer> entry : Pots.unmatched(game).entrySet()) {
            Player player = entry.getKey();
            int amount = Math.min(entry.getValue(), game.getCurrentPot());
            if (amount <= 0) {
                continue;
            }
            player.setChips(player.getChips() + amount);
            player.setTotalBetInRound(player.getTotalBetInRound() - amount);
            player.setBetAmount(Math.max(0, player.getBetAmount() - amount));
            player.setAllIn(false);
            game.setCurrentPot(game.getCurrentPot() - amount);
            recorder.record(() -> handHistoryService.recordUncalledBet(game.getId(), player, amount, street));
            log.append(String.format("Returned %d to %s (nobody matched it). ", amount, player.getName()));
            logger.info("Returned {} to {}: nobody matched it", amount, player.getName());
        }
    }

    /** Counts the hand just played for everybody who was dealt into it. */
    private void recordHandResult(Game game, Map<Player, Integer> won) {
        boolean cash = !game.isTournamentTable();
        for (Player player : game.getPlayers()) {
            boolean hasCards = !player.getHand().isEmpty();
            int bets = player.getTotalBetInRound();
            boolean shown = isShownAtShowdown(game, player, won);
            recorder.record(() -> recordPlayerResult(game.getId(), player, hasCards, bets, won.get(player), shown, cash));
        }
    }

    /**
     * Records a seat's result in the hand history, and at a cash table in the player's
     * statistics too. Tournament hands keep their own history (tagged with the tournament)
     * and never touch the cash statistics: a tournament's results are its finishing places.
     */
    private void recordPlayerResult(UUID gameId, Player player, boolean hasCards, int bets, Integer won, boolean shown,
                                    boolean cash) {
        // A player who left the hand and has sat back down has no cards, but was in it.
        if (!hasCards && !handHistoryService.wasDealtIn(gameId, player.getId())) {
            return;
        }
        String name = player.getName();
        int putIn = bets + handHistoryService.deadMoney(gameId, player.getId());
        if (cash) {
            playerStatisticsService.recordHandPlayed(name,
                    handHistoryService.putInVoluntarily(gameId, player.getId()),
                    handHistoryService.raisedPreFlop(gameId, player.getId()));
            if (won != null) {
                playerStatisticsService.recordWin(name, won);
                playerStatisticsService.recordCost(name, putIn);
            } else {
                playerStatisticsService.recordLoss(name, putIn);
            }
        }
        handHistoryService.recordPlayerResult(gameId, player, putIn, won == null ? 0 : won, shown);
    }

    private void finishRecording(Game game, String winnerName, String handDescription, int pot) {
        List<Card> board = List.copyOf(game.getCommunityCards());
        recorder.record(() -> {
            handHistoryService.recordCommunityCards(game.getId(), board);
            handHistoryService.finishRecording(game.getId(), winnerName, handDescription, pot);
        });
    }

    /** Whether the table was shown this player's cards as the hand ended, as {@code GameViewDto} shows it. */
    private static boolean isShownAtShowdown(Game game, Player player, Map<Player, Integer> won) {
        boolean contested = game.getPlayersStillInHand().size() >= 2;
        return !player.isFolded() && (game.isCardsExposed() || (contested && won.containsKey(player)));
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

        // Chips added during the hand join their stacks now that it is over -- before
        // busted stacks are counted, so a player who topped up and then lost the hand
        // plays on with what they added. Never past the table maximum: a stack that won
        // big in the meantime takes only what still fits.
        int maxStack = game.getBigBlind() * MAX_BUY_IN_BIG_BLINDS;
        for (Player p : game.getPlayers()) {
            if (p.getPendingTopUp() > 0) {
                int fits = Math.max(0, maxStack - p.getChips());
                p.setChips(p.getChips() + Math.min(p.getPendingTopUp(), fits));
                p.setPendingTopUp(0);
            }
        }

        // Nobody is being asked to act between hands. Leaving the last turn's deadline
        // on the table is what had a timer draining away over the winner's seat while
        // the result was being shown.
        clearTurnClock(game);
        game.setRunoutNextAt(null);

        // Away mode starts now for every cash seat that will not be dealt the next hand:
        // a player who has just lost their last chip, and one who asked to sit out while
        // this hand was still being played. Both keep the seat for a while, to come back
        // (or refill) if they want to. A tournament bust is the tournament's business.
        if (!game.isTournamentTable()) {
            Instant deadline = Instant.now().plusSeconds(refillSeconds);
            game.getPlayers().stream()
                    .filter(p -> isAwayMode(p) && p.getRefillDeadline() == null)
                    .forEach(p -> p.setRefillDeadline(deadline));
        }
    }

    /**
     * Whether a cash seat belongs in away mode once no hand is holding it: its player sat
     * out, or it has nothing left to play with.
     */
    private static boolean isAwayMode(Player player) {
        return !player.isLeaving() && (player.isAway() || player.getChips() <= 0);
    }

    /**
     * Everybody else folded. Settled exactly as a showdown is ({@link #settle}): the winner's
     * own unmatched bet comes back to them rather than being counted as won, and a winner who
     * is all in for less than others put in takes only what they matched -- the rest goes
     * back to whoever put it in.
     */
    private void awardPotToSingleWinner(Game game, Player winner) {
        settle(game);
        logger.info("Player {} wins {} - all opponents folded", winner.getName(), game.getWinningAmount());
    }


    /**
     * A pot's winners in seat order starting from the first seat left of the button --
     * the order odd chips are handed out in.
     */
    private List<Player> orderFromLeftOfButton(Game game, List<Player> winners) {
        if (winners.size() <= 1) {
            return winners;
        }
        List<Player> seats = game.getPlayers();
        int dealer = game.getDealerPosition();
        int size = Math.max(1, seats.size());
        return winners.stream()
                .sorted(Comparator.comparingInt(p -> Math.floorMod(seats.indexOf(p) - dealer - 1, size)))
                .toList();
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

    /** True when no player in the hand has a decision to make before the showdown. */
    private boolean nobodyLeftToAct(Game game) {
        List<Player> canAct = game.getPlayers().stream().filter(Player::canAct).toList();
        if (canAct.isEmpty()) {
            return true;
        }
        return canAct.size() == 1
                && canAct.get(0).getBetAmount() >= game.getCurrentBet()
                && game.getPlayersStillInHand().size() > 1;
    }

    /** Records what every seat holds as a hand is dealt. */
    private void snapshotHandStartChips(Game game) {
        game.getPlayers().forEach(p -> p.setHandStartChips(p.getChips()));
    }

    private void rejectTournamentTable(Game game, String reason) {
        if (game.isTournamentTable()) {
            throw new IllegalStateException(reason);
        }
    }

    // ------------------------------------------------------------------
    // Things a seated player can do besides act on their turn
    // ------------------------------------------------------------------

    /**
     * Buys a busted cash seat back in, ending the countdown to losing it.
     *
     * <p>Allowed once the seat's stack is empty and it is not in a hand being played. A
     * player who is all in has an empty stack but is still in the hand: chips cannot join a
     * stack mid-hand, where they would change what the all-in is worth and could take it past
     * the table maximum once the pot is won. They refill when the hand is over.
     */
    @CacheEvict(value = "games", key = "#gameId")
    public Game refill(UUID gameId, UUID playerId, int amount) {
        Game game = findGameById(gameId);
        rejectTournamentTable(game, "Tournament chips cannot be refilled");
        Player player = findPlayerInGame(game, playerId);

        if (player.isLeaving()) {
            throw new IllegalStateException("This seat has been given up");
        }
        if (player.getChips() > 0) {
            throw new IllegalStateException("You can only refill once your stack is empty");
        }
        if (isInLiveHand(game, player)) {
            throw new IllegalStateException("You are still in this hand: refill when it is over");
        }
        int min = game.getBigBlind() * MIN_REFILL_BIG_BLINDS;
        int max = game.getBigBlind() * MAX_REFILL_BIG_BLINDS;
        if (amount < min || amount > max) {
            throw new IllegalArgumentException("Refill must be between " + min + " and " + max);
        }

        // Refilling is coming back: it ends away mode whichever way the seat got there.
        player.setChips(amount);
        player.setAway(false);
        player.setRefillDeadline(null);
        waitIfBlindsOwed(player);

        Game saved = gameRepository.save(game);
        presenceService.touch(gameId, playerId);
        notificationService.broadcastGameUpdate(saved);
        logger.info("{} refilled to {} at table {}", player.getName(), amount, gameId);
        return saved;
    }

    /**
     * Adds chips to a stack that is not empty, up to the table maximum of
     * {@value #MAX_BUY_IN_BIG_BLINDS} big blinds. An empty stack is refilled instead
     * ({@link #refill}), as a new buy-in.
     *
     * <p>Between hands the chips go straight onto the stack. During a hand the player is
     * in, they wait for it to end: chips cannot join a stack mid-hand, where they would
     * change what an all-in is worth. Either way the stack and anything already waiting
     * may not come to more than the maximum.
     */
    @CacheEvict(value = "games", key = "#gameId")
    public Game topUp(UUID gameId, UUID playerId, int amount) {
        Game game = findGameById(gameId);
        rejectTournamentTable(game, "Chips cannot be added at a tournament table");
        Player player = findPlayerInGame(game, playerId);

        if (player.isLeaving()) {
            throw new IllegalStateException("This seat has been given up");
        }
        if (player.getChips() <= 0) {
            throw new IllegalStateException("Your stack is empty: refill it instead");
        }
        if (amount <= 0) {
            throw new IllegalArgumentException("Add at least one chip");
        }
        int room = game.getBigBlind() * MAX_BUY_IN_BIG_BLINDS - player.getChips() - player.getPendingTopUp();
        if (room <= 0) {
            throw new IllegalStateException("Your stack is already at the table maximum of "
                    + MAX_BUY_IN_BIG_BLINDS + " big blinds");
        }
        if (amount > room) {
            throw new IllegalArgumentException("You can add at most " + room + " chips");
        }

        boolean inLiveHand = game.getTableStatus() == TableStatus.RUNNING && !game.isFinished()
                && !player.isSittingOut();
        if (inLiveHand) {
            player.setPendingTopUp(player.getPendingTopUp() + amount);
        } else {
            player.setChips(player.getChips() + amount);
        }

        Game saved = gameRepository.save(game);
        notificationService.broadcastGameUpdate(saved);
        logger.info("{} added {} chips at table {}{}", player.getName(), amount, gameId,
                inLiveHand ? " (after this hand)" : "");
        return saved;
    }

    /**
     * Sits a player out, or brings them back.
     *
     * <p>Takes effect from the next deal: a hand already under way is played out (or
     * folded) as normal. A seat sitting out keeps its chips and its place, and is not
     * dealt in or charged blinds while it is out.
     *
     * <p>Sitting out puts the seat in away mode, whose countdown to losing the seat runs on
     * the server ({@link Player#getRefillDeadline()}) so a reload or reconnect can neither
     * reset nor skip it. It starts at once when the player holds no cards in a live hand,
     * and otherwise when that hand ends. The seat row is versioned and the deal writes it
     * too, so a sit-out racing the next deal lands either before it (not dealt in) or
     * after it (plays that hand out, then goes away) -- the loser of the race is rejected
     * rather than half-applied.
     *
     * <p>Coming back cancels the countdown, but an empty stack stays in away mode until it
     * is refilled: there is nothing to deal it in with.
     */
    @CacheEvict(value = "games", key = "#gameId")
    public Game setSittingOut(UUID gameId, UUID playerId, boolean away) {
        Game game = findGameById(gameId);
        rejectTournamentTable(game, "You cannot sit out of a tournament");
        Player player = findPlayerInGame(game, playerId);

        player.setAway(away);
        if (away) {
            boolean inLiveHand = game.getTableStatus() == TableStatus.RUNNING && !game.isFinished()
                    && !player.isSittingOut();
            if (!inLiveHand && player.getRefillDeadline() == null) {
                player.setRefillDeadline(Instant.now().plusSeconds(refillSeconds));
            }
        } else {
            if (player.getChips() > 0) {
                player.setRefillDeadline(null);
            }
            waitIfBlindsOwed(player);
        }

        Game saved = gameRepository.save(game);
        notificationService.broadcastGameUpdate(saved);
        logger.info("{} {} at table {}", player.getName(), away ? "sat out" : "is back", gameId);
        return saved;
    }

    /**
     * A player coming back after the blinds passed them by waits for the big blind, or posts
     * what they missed to play sooner ({@link #postBlindNow}).
     */
    private static void waitIfBlindsOwed(Player player) {
        if (player.isMissedBigBlind() || player.isMissedSmallBlind()) {
            player.setWaitingForBigBlind(true);
        }
    }

    /**
     * Cash tables: a player waiting for the big blind chooses to post now and be dealt into
     * the next hand wherever they sit (a big blind, live, and a small blind they missed, dead),
     * or goes back to waiting for the big blind to reach them.
     */
    @CacheEvict(value = "games", key = "#gameId")
    public Game postBlindNow(UUID gameId, UUID playerId, boolean post) {
        Game game = findGameById(gameId);
        rejectTournamentTable(game, "Tournament blinds are not posted early");
        Player player = findPlayerInGame(game, playerId);
        if (post && !player.isWaitingForBigBlind()) {
            throw new IllegalStateException("You are not waiting for the big blind");
        }
        player.setPostBlindNow(post && player.isWaitingForBigBlind());

        Game saved = gameRepository.save(game);
        notificationService.broadcastGameUpdate(saved);
        logger.info("{} {} at table {}", player.getName(), post ? "will post now" : "will wait for the big blind", gameId);
        return saved;
    }

    /** Whether the seat holds cards in a hand that is still being played. */
    private static boolean isInLiveHand(Game game, Player player) {
        return game.getTableStatus() == TableStatus.RUNNING && !game.isFinished()
                && !player.isSittingOut() && !player.isFolded();
    }

    /**
     * Clears the last hand's board and result from a table that is not going to deal.
     * See {@link Game#clearFinishedHand()}.
     */
    @CacheEvict(value = "games", key = "#gameId")
    public Game clearFinishedHand(UUID gameId) {
        Game game = findGameById(gameId);
        if (game.getTableStatus() == TableStatus.RUNNING || !game.hasLeftoverHand()) {
            return game;
        }

        game.clearFinishedHand();

        Game saved = gameRepository.save(game);
        notificationService.broadcastGameUpdate(saved);
        logger.info("Cleared the finished hand from idle table {}", gameId);
        return saved;
    }

    /**
     * Shows hole cards to the whole table, or hides them again. A player may do either at
     * any time they hold cards: while the hand is being played, after folding, or once it
     * is over. A card stays shown until it is hidden again or the next hand is dealt; a
     * showdown or an all-in runout shows the whole hand whatever is set here.
     *
     * @param cards bit 0 for the first card, bit 1 for the second
     * @param shown true to show those cards, false to hide them; the others stay as they are
     */
    @CacheEvict(value = "games", key = "#gameId")
    public Game showCards(UUID gameId, UUID playerId, int cards, boolean shown) {
        Game game = findGameById(gameId);
        Player player = findPlayerInGame(game, playerId);

        if (player.getHand().isEmpty()) {
            throw new IllegalStateException("You have no cards to show");
        }
        // Nobody may look at their cards until the straddles are settled, and showing them
        // to the table would show them to their owner too.
        if (game.isStraddleOpen()) {
            throw new IllegalStateException("Your cards are turned over once the straddles are settled");
        }
        int allCards = (1 << player.getHand().size()) - 1;
        if ((cards & allCards) == 0) {
            throw new IllegalArgumentException("Choose a card to show");
        }

        int now = shown ? player.getShownCards() | cards : player.getShownCards() & ~cards;
        player.setShownCards(now & allCards);

        Game saved = gameRepository.save(game);
        notificationService.broadcastGameUpdate(saved);
        return saved;
    }

    /** The account's picture, or null when it has none or cannot be looked up. */
    private String avatarFor(UUID userId) {
        if (userRepository == null || userId == null) {
            return null;
        }
        try {
            return userRepository.findById(userId).map(u -> u.getAvatarUrl()).orElse(null);
        } catch (RuntimeException e) {
            logger.debug("Could not look up avatar for {}: {}", userId, e.getMessage());
            return null;
        }
    }

    // ------------------------------------------------------------------
    // Tournament tables
    //
    // A tournament table is an ordinary table that the tournament director, rather than
    // the players or the cash table clock, seats and deals. Everything here is only ever
    // called between hands: moving a player or changing a stack mid-hand would shift the
    // indices the live hand is keeping.
    // ------------------------------------------------------------------

    /** Creates an empty table for a tournament, playing the given level. */
    public Game createTournamentTable(UUID tournamentId, String name, int seats,
                                      int smallBlind, int bigBlind, int ante) {
        Game game = new Game();
        game.setName(name);
        game.setTournamentId(tournamentId);
        // A tournament table seats nine at most, whatever it is asked for.
        game.setMaxSeats(Math.max(MIN_SEATS_PER_TABLE, Math.min(com.truholdem.model.Tournament.MAX_SEATS_PER_TABLE, seats)));
        game.setSmallBlind(smallBlind);
        game.setBigBlind(bigBlind);
        game.setAnte(ante);
        game.setMinRaiseAmount(bigBlind);
        game.setTurnSeconds(turnSeconds);
        game.setTableStatus(TableStatus.WAITING);
        return gameRepository.save(game);
    }

    /**
     * Seats a tournament player with the stack they bring.
     *
     * <p>A player moved to a table that is mid-hand sits out the rest of it and is dealt in
     * from the next one, as a player arriving at a cash table is.
     *
     * @param seat the seat to take, or a negative number (or a taken seat) for the lowest free one
     */
    @CacheEvict(value = "games", key = "#gameId")
    public Game seatTournamentPlayer(UUID gameId, UUID userId, String name, int chips, int seat) {
        return seatTournamentPlayer(gameId, userId, name, chips, seat, 0);
    }

    /**
     * Seats a tournament player with the stack and time bank they bring. At a table that has
     * already dealt, the seat is marked new: it is dealt in from the next hand, unless it is
     * that hand's small blind or button seat (see the dead-button rules above).
     */
    @CacheEvict(value = "games", key = "#gameId")
    public Game seatTournamentPlayer(UUID gameId, UUID userId, String name, int chips, int seat, int timeBankSeconds) {
        Game game = findGameById(gameId);
        boolean midHand = game.getTableStatus() == TableStatus.RUNNING && !game.isFinished();
        if (game.isTournamentTable() && game.getPlayers().size()
                >= Math.min(game.getMaxSeats(), com.truholdem.model.Tournament.MAX_SEATS_PER_TABLE)) {
            throw new IllegalStateException("This tournament table is full");
        }

        if (game.getPlayers().stream().anyMatch(p -> userId.equals(p.getUserId()))) {
            throw new IllegalStateException(name + " is already seated at this table");
        }
        boolean seatFree = seat >= 0 && seat < game.getMaxSeats()
                && game.getPlayers().stream().noneMatch(p -> p.getSeatPosition() == seat);
        int seatToTake = seatFree
                ? seat
                : game.findFreeSeat().orElseThrow(() -> new IllegalStateException("This table is full"));

        Player player = new Player(name, chips);
        player.setUserId(userId);
        player.setAvatarUrl(avatarFor(userId));
        player.setSeatPosition(seatToTake);
        player.setTimeBankSeconds(timeBankSeconds);
        player.setNewToTable(game.hasDealtAHand());
        game.seatPlayer(player);

        if (midHand) {
            player.setFolded(true);
            player.setSittingOut(true);
        }

        Game saved = gameRepository.save(game);
        presenceService.touch(gameId, player.getId());
        notificationService.broadcastGameUpdate(saved);
        return saved;
    }

    /**
     * Takes a tournament player off a table -- to move them, or because they are out.
     *
     * @return the chips they were sitting with
     */
    @CacheEvict(value = "games", key = "#gameId")
    public int unseatTournamentPlayer(UUID gameId, UUID userId) {
        Game game = findGameById(gameId);
        requireBetweenHands(game);

        Optional<Player> seat = game.getPlayers().stream()
                .filter(p -> userId.equals(p.getUserId()))
                .findFirst();
        if (seat.isEmpty()) {
            return 0;
        }
        int chips = seat.get().getChips();
        releaseSeat(game, seat.get());

        Game saved = gameRepository.save(game);
        notificationService.broadcastGameUpdate(saved);
        return chips;
    }

    /** Adds chips to a tournament seat: a rebuy or an add-on. Between hands only. */
    @CacheEvict(value = "games", key = "#gameId")
    public Game addTournamentChips(UUID gameId, UUID userId, int chips) {
        return adjustTournamentChips(gameId, userId, chips);
    }

    /**
     * Changes a tournament seat's stack by {@code delta} chips (an administrator's audited
     * correction moves chips between two seats with a pair of these). Between hands only, and
     * never below zero.
     */
    @CacheEvict(value = "games", key = "#gameId")
    public Game adjustTournamentChips(UUID gameId, UUID userId, int delta) {
        Game game = findGameById(gameId);
        requireBetweenHands(game);

        Player seat = game.getPlayers().stream()
                .filter(p -> userId.equals(p.getUserId()))
                .findFirst()
                .orElseThrow(() -> new NoSuchElementException("Player is not seated at this table"));
        if (seat.getChips() + delta < 0) {
            throw new IllegalArgumentException("A stack cannot go below zero");
        }
        seat.setChips(seat.getChips() + delta);

        Game saved = gameRepository.save(game);
        notificationService.broadcastGameUpdate(saved);
        return saved;
    }

    /**
     * Deals the next hand at a tournament table, at the level the tournament is on now.
     *
     * <p>The level is applied here, as the hand is dealt, because a new level takes effect
     * from the next hand rather than in the middle of one (TDA rule 23).
     */
    @CacheEvict(value = "games", key = "#gameId")
    public Game startTournamentHand(UUID gameId, int smallBlind, int bigBlind, int ante) {
        Game game = findGameById(gameId);
        if (!game.isTournamentTable()) {
            throw new IllegalStateException("Not a tournament table");
        }
        game.setSmallBlind(smallBlind);
        game.setBigBlind(bigBlind);
        game.setAnte(ante);
        game.setMinRaiseAmount(bigBlind);
        return dealNextHand(game);
    }

    /**
     * Calls off the hand in progress at a tournament table, as a floor would a misdeal or an
     * interrupted hand: every player dealt into it gets back exactly the stack they started
     * it with, and the table waits for its next deal. Refused if those stacks do not add up
     * to the chips now at the table, which would mean the hand's own records are wrong.
     *
     * @return the stacks restored, by seat id
     */
    @CacheEvict(value = "games", key = "#gameId")
    public Map<UUID, Integer> voidTournamentHand(UUID gameId) {
        Game game = findGameById(gameId);
        if (!game.isTournamentTable()) {
            throw new IllegalStateException("Only a tournament table's hand can be voided here");
        }
        if (game.getTableStatus() != TableStatus.RUNNING || game.isFinished()) {
            throw new IllegalStateException("No hand is in progress at this table");
        }
        List<Player> dealt = game.getPlayers().stream().filter(p -> !p.getHand().isEmpty()).toList();
        long before = dealt.stream().mapToLong(Player::getHandStartChips).sum();
        long now = dealt.stream().mapToLong(Player::getChips).sum() + game.getCurrentPot();
        if (before != now) {
            throw new IllegalStateException("The hand's starting stacks (" + before + ") do not match the chips at "
                    + "the table (" + now + "): correct the stacks instead");
        }
        Map<UUID, Integer> restored = new LinkedHashMap<>();
        for (Player p : dealt) {
            p.setChips(p.getHandStartChips());
            p.setBetAmount(0);
            p.setTotalBetInRound(0);
            p.setAllIn(false);
            p.setTimeBankStartedAt(null);
            restored.put(p.getId(), p.getChips());
        }
        game.setCurrentPot(0);
        game.setCurrentBet(0);
        game.getPotShares().clear();
        game.setFinished(true);
        game.setHandEndedAt(Instant.now());
        game.setRunoutNextAt(null);
        game.setStraddleOpen(false);
        clearTurnClock(game);
        game.setTableStatus(TableStatus.WAITING);
        game.nextActionSequence();
        game.setWinnerName(null);
        game.setWinningHandDescription("Hand voided");
        game.getWinnerIds().clear();

        Game saved = gameRepository.save(game);
        notificationService.broadcastGameUpdate(saved);
        logger.warn("Hand {} at tournament table {} voided: stacks restored {}", game.getHandNumber(), gameId, restored);
        return restored;
    }

    /**
     * Gives the seat on the clock its time bank: called when its turn has run out. Returns
     * false (and does nothing) when the seat has no bank left, is already drawing on it, is
     * away (two timeouts running), or the turn has moved on since {@code expectedSequence}.
     */
    @CacheEvict(value = "games", key = "#gameId")
    public boolean startTimeBank(UUID gameId, UUID playerId, int expectedSequence) {
        Game game = findGameById(gameId);
        if (game.getActionSequence() != expectedSequence || game.getTableStatus() != TableStatus.RUNNING
                || game.isFinished()) {
            return false;
        }
        Player current = game.getCurrentPlayer();
        if (current == null || !current.getId().equals(playerId) || current.isUsingTimeBank()
                || current.getTimeBankSeconds() <= 0 || current.getConsecutiveTimeouts() >= ABSENT_AFTER_TIMEOUTS) {
            return false;
        }
        Instant now = Instant.now();
        current.setTimeBankStartedAt(now);
        game.setTurnEndsAt(now.plusSeconds(current.getTimeBankSeconds()));
        Game saved = gameRepository.save(game);
        notificationService.broadcastGameUpdate(saved);
        return true;
    }

    /** Closes a tournament table for good: it was broken up, or the tournament is over. */
    @CacheEvict(value = "games", key = "#gameId")
    public Game closeTournamentTable(UUID gameId) {
        Game game = findGameById(gameId);
        game.setTableStatus(TableStatus.CLOSED);
        clearTurnClock(game);
        game.getPlayers().forEach(p -> presenceService.forget(gameId, p.getId()));

        Game saved = gameRepository.save(game);
        notificationService.broadcastGameUpdate(saved);
        return saved;
    }

    private void requireBetweenHands(Game game) {
        if (game.getTableStatus() == TableStatus.RUNNING && !game.isFinished()) {
            throw new IllegalStateException("A hand is in progress at this table");
        }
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
