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
            @Value("${app.table.turn-seconds:30}") int turnSeconds,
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
        return act(gameId, playerId, action, amount, false);
    }

    /**
     * Acts for a seat whose turn clock ran out.
     *
     * <p>Separate from {@link #playerAct} so the table can tell a player who acted from one
     * the clock acted for: the second is counted, and a seat that keeps timing out gets a
     * shorter clock at a tournament table rather than stalling every hand.
     */
    @CacheEvict(value = "games", key = "#gameId")
    public Game playerActOnTimeout(UUID gameId, UUID playerId, PlayerAction action) {
        return act(gameId, playerId, action, 0, true);
    }

    private Game act(UUID gameId, UUID playerId, PlayerAction action, int amount, boolean timedOut) {
        return metricsService.timeActionProcessing(() -> {
            Game game = findGameById(gameId);
            Player player = findPlayerInGame(game, playerId);

            // Before the first deal and between hands the table still has a "current
            // player" left over, and everybody's cards are either none or the last hand's.
            if (game.getTableStatus() != TableStatus.RUNNING || game.isFinished()) {
                throw new IllegalStateException("No hand is being played at this table");
            }
            if (game.getRunoutNextAt() != null) {
                throw new IllegalStateException("The board is being run out; there is nothing to act on");
            }
            validatePlayerTurn(game, playerId);
            validatePlayerCanAct(player);

            player.setConsecutiveTimeouts(timedOut ? player.getConsecutiveTimeouts() + 1 : 0);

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

            int moved = actualAmount;
            GamePhase street = game.getPhase();
            boolean allIn = player.isAllIn();
            recorder.record(() -> {
                handHistoryService.recordAction(gameId, player, action, moved, street);
                playerStatisticsService.recordAction(player.getName(), action.name());
                if (allIn) {
                    playerStatisticsService.recordAllIn(player.getName());
                }
            });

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
     * see them in. They buy in again, because the stack they left with went with them.
     */
    private Game reclaimSeat(Game game, Player seat, int startingChips) {
        game.markSeatingChanged();
        seat.setLeaving(false);
        seat.setPendingTopUp(0);
        seat.setAway(false);
        seat.setRefillDeadline(null);
        seat.setAvatarUrl(avatarFor(seat.getUserId()));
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

        boolean wasTheirTurn = player.equals(game.getCurrentPlayer());
        player.setFolded(true);
        player.setHasActed(true);
        GamePhase street = game.getPhase();
        recorder.record(() -> handHistoryService.recordAction(game.getId(), player, PlayerAction.FOLD, 0, street));

        if (wasTheirTurn || game.getPlayersStillInHand().size() <= 1) {
            advanceGame(game);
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
        if (game.hasDealtAHand()) {
            game.resetForNewHand();
        } else {
            game.getPlayers().forEach(p -> {
                p.setFolded(false);
                p.setSittingOut(false);
            });
            game.placeFirstButton();
            game.setHandNumber(1);
        }

        // Seats with nothing to play, or whose player is sitting out, watch this hand.
        game.getPlayers().stream()
                .filter(p -> !p.isDealable())
                .forEach(p -> {
                    p.setFolded(true);
                    p.setSittingOut(true);
                });

        Deck deck = new Deck();
        deck.shuffle();
        snapshotHandStartChips(game);
        dealHoleCards(game, deck);
        game.setDeck(deck.getCards());
        postBlinds(game);
        game.setPhase(GamePhase.PRE_FLOP);
        game.setTableStatus(TableStatus.RUNNING);

        Game saved = gameRepository.save(game);
        // Taken now, as the hand was dealt: a hand the blinds decide is over before it is recorded.
        HandHistory dealt = new HandHistory(saved);
        dealt.recordPosts(saved);
        recorder.record(() -> handHistoryService.startRecording(dealt));

        // The blinds can leave nobody with a decision to make -- everyone all in, or the
        // one player who is not already matching the bet. Waiting for an action that
        // cannot come would freeze the table, since the clock never acts for an all-in
        // seat; the board is run out instead.
        if (nobodyLeftToAct(saved)) {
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
                if (player.getChips() > 0 && !player.isFolded()) {
                    player.addCardToHand(deck.drawCard());
                }
            }
        }
    }

    private void postBlinds(Game game) {
        List<Player> activePlayers = getActivePlayersInOrder(game);
        if (activePlayers.size() < 2)
            return;

        int dealerPos = dealerIndexAmong(game, activePlayers);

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

        // A blind can put a short stack all in, and an all-in player has nothing to decide:
        // the action starts with the first player after them who can still act.
        Player firstToAct = activePlayers.get(firstToActPos);
        for (int i = 0; i < activePlayers.size() && !firstToAct.canAct(); i++) {
            firstToAct = activePlayers.get((firstToActPos + i + 1) % activePlayers.size());
        }
        giveTurnTo(game, game.getPlayers().indexOf(firstToAct));

        logger.debug("Blinds posted: {} (SB: {}), {} (BB: {})",
                sbPlayer.getName(), sbAmount, bbPlayer.getName(), bbAmount);
    }

    /**
     * Where the button sits among the players dealt into this hand.
     *
     * <p>Normally the button is on one of them. When it has landed on a seat that is not
     * in the hand -- the first hand at a table whose first seat is sitting out -- it moves
     * on to the next player who is, and the table's record of the button moves with it.
     */
    private int dealerIndexAmong(Game game, List<Player> activePlayers) {
        List<Player> players = game.getPlayers();
        int dealer = game.getDealerPosition();
        if (dealer >= 0 && dealer < players.size()) {
            int index = activePlayers.indexOf(players.get(dealer));
            if (index >= 0) {
                return index;
            }
            for (int i = 1; i <= players.size(); i++) {
                Player next = players.get((dealer + i) % players.size());
                int nextIndex = activePlayers.indexOf(next);
                if (nextIndex >= 0) {
                    game.setDealerPosition(players.indexOf(next));
                    game.setButtonSeatPosition(next.getSeatPosition());
                    return nextIndex;
                }
            }
        }
        return Math.floorMod(dealer, activePlayers.size());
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
        returnUncalledBet(game);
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

    public ShowdownResult resolveShowdown(Game game) {
        logger.info("Resolving showdown for game {}", game.getId());

        returnUncalledBet(game);

        List<Player> playersInHand = game.getPlayersStillInHand();
        // What each winner takes from all the pots together, the main pot's winners first.
        Map<Player, Integer> won = new LinkedHashMap<>();
        Map<Player, HandRanking> winningHands = new HashMap<>();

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
            List<Player> potWinners = orderFromLeftOfButton(game, findBestHands(rankings));

            if (potWinners.isEmpty()) {
                logger.warn("No winners found for pot - skipping distribution");
                continue;
            }

            int winAmount = pot.amount / potWinners.size();
            int remainder = pot.amount % potWinners.size();

            // Odd chips go one each to the winners nearest the button's left (TDA rule 20).
            for (int i = 0; i < potWinners.size(); i++) {
                Player winner = potWinners.get(i);
                int amount = winAmount + (i < remainder ? 1 : 0);
                winner.addWinnings(amount);
                won.merge(winner, amount, Integer::sum);

                HandRanking ranking = rankings.get(winner);
                winningHands.put(winner, ranking);
                logger.info("Player {} wins {} with {}",
                        winner.getName(), amount, ranking.getDescription());
            }
        }

        List<WinnerInfo> allWinners = new ArrayList<>();
        won.forEach((winner, amount) -> allWinners.add(new WinnerInfo(
                winner.getId(),
                winner.getName(),
                amount,
                winningHands.get(winner).getDescription(),
                new ArrayList<>(winner.getHand()))));

        // Once a hand for each player, however many pots it was split into.
        for (Player player : playersInHand) {
            boolean isWinner = won.containsKey(player);
            boolean allIn = player.isAllIn();
            recorder.record(() -> {
                playerStatisticsService.recordShowdown(player.getName(), isWinner);
                if (allIn) {
                    playerStatisticsService.recordAllInResult(player.getName(), isWinner);
                }
            });
        }
        recordHandResult(game, won);

        game.setFinished(true);
        game.setCurrentPot(0);
        releaseTableForNextHand(game);

        WinnerInfo mainWinner = allWinners.stream()
                .max(Comparator.comparingInt(WinnerInfo::getAmountWon))
                .orElse(null);
        if (mainWinner != null) {
            game.setWinnerName(mainWinner.getPlayerName());
            game.setWinningHandDescription(mainWinner.getHandDescription());
            game.setWinningAmount(mainWinner.getAmountWon());
            game.getWinnerIds().clear();
            allWinners.forEach(w -> game.getWinnerIds().add(w.getPlayerId()));
        }

        int totalWon = allWinners.stream().mapToInt(WinnerInfo::getAmountWon).sum();
        String message = buildWinMessage(allWinners);

        ShowdownResult result = new ShowdownResult(allWinners, totalWon, message);

        if (mainWinner != null) {
            finishRecording(game, mainWinner.getPlayerName(), mainWinner.getHandDescription(), totalWon);
        }

        notificationService.broadcastShowdown(game, result);

        return result;
    }

    /**
     * Gives back the part of a bet that nobody called.
     *
     * <p>A player who bets more than anybody else can match is only risking what was
     * matched. Left in the pot, the rest made a side pot of its own that only they could
     * take -- so the loser of an all-in against a shorter stack was announced as a winner,
     * and, when that came to more than the pot they had lost, as the hand's only winner.
     */
    private void returnUncalledBet(Game game) {
        Player top = null;
        int second = 0;
        for (Player player : game.getPlayers()) {
            if (top == null || player.getTotalBetInRound() > top.getTotalBetInRound()) {
                second = top == null ? 0 : top.getTotalBetInRound();
                top = player;
            } else {
                second = Math.max(second, player.getTotalBetInRound());
            }
        }
        int uncalled = top == null ? 0 : top.getTotalBetInRound() - second;
        if (uncalled <= 0 || top.isFolded() || game.getCurrentPot() < uncalled) {
            return;
        }

        top.setChips(top.getChips() + uncalled);
        top.setTotalBetInRound(top.getTotalBetInRound() - uncalled);
        top.setBetAmount(Math.max(0, top.getBetAmount() - uncalled));
        top.setAllIn(false);
        game.setCurrentPot(game.getCurrentPot() - uncalled);
        Player returnedTo = top;
        GamePhase street = game.getPhase();
        recorder.record(() -> handHistoryService.recordUncalledBet(game.getId(), returnedTo, uncalled, street));
        logger.info("Returned {} to {}: nobody called it", uncalled, top.getName());
    }

    /** Counts the hand just played for everybody who was dealt into it. */
    private void recordHandResult(Game game, Map<Player, Integer> won) {
        for (Player player : game.getPlayers()) {
            boolean hasCards = !player.getHand().isEmpty();
            int bets = player.getTotalBetInRound();
            boolean shown = isShownAtShowdown(game, player, won);
            recorder.record(() -> recordPlayerResult(game.getId(), player, hasCards, bets, won.get(player), shown));
        }
    }

    private void recordPlayerResult(UUID gameId, Player player, boolean hasCards, int bets, Integer won, boolean shown) {
        // A player who left the hand and has sat back down has no cards, but was in it.
        if (!hasCards && !handHistoryService.wasDealtIn(gameId, player.getId())) {
            return;
        }
        String name = player.getName();
        int putIn = bets + handHistoryService.deadMoney(gameId, player.getId());
        playerStatisticsService.recordHandPlayed(name,
                handHistoryService.putInVoluntarily(gameId, player.getId()),
                handHistoryService.raisedPreFlop(gameId, player.getId()));
        if (won != null) {
            playerStatisticsService.recordWin(name, won);
            playerStatisticsService.recordCost(name, putIn);
        } else {
            playerStatisticsService.recordLoss(name, putIn);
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
        recordHandResult(game, Map.of(winner, potAmount));
        releaseTableForNextHand(game);

        finishRecording(game, winner.getName(), "All opponents folded", potAmount);

        logger.info("Player {} wins {} - all opponents folded", winner.getName(), potAmount);
    }

    /**
     * Splits the pot into a main pot and side pots.
     *
     * <p>Every seat's contribution counts -- a player who folded after putting chips in
     * left those chips in the pot -- but only players still in the hand can win any of it.
     * Money that belongs to nobody's bet (antes and dead blinds) goes into the main pot,
     * which everybody still in the hand is eligible for. However the levels fall, the pots
     * always add up to the whole of {@code currentPot}, so a hand can never make chips
     * appear or disappear -- which a tournament, where chips are the score, relies on.
     */
    private List<PotInfo> calculatePots(Game game) {
        List<Player> playersInHand = game.getPlayersStillInHand();
        List<UUID> inHandIds = playersInHand.stream().map(Player::getId).toList();

        // Levels at which a pot closes: each all-in amount among players still in, then
        // the largest contribution anybody made.
        List<Integer> levels = new ArrayList<>(playersInHand.stream()
                .filter(Player::isAllIn)
                .map(Player::getTotalBetInRound)
                .distinct()
                .sorted()
                .toList());
        int maxContribution = game.getPlayers().stream()
                .mapToInt(Player::getTotalBetInRound)
                .max()
                .orElse(0);
        if (levels.isEmpty() || levels.get(levels.size() - 1) < maxContribution) {
            levels.add(maxContribution);
        }

        List<PotInfo> pots = new ArrayList<>();
        int previousLevel = 0;
        for (int level : levels) {
            int amount = 0;
            for (Player p : game.getPlayers()) {
                amount += Math.max(0, Math.min(p.getTotalBetInRound(), level) - previousLevel);
            }
            final int floor = level;
            List<UUID> eligible = playersInHand.stream()
                    .filter(p -> p.getTotalBetInRound() >= floor)
                    .map(Player::getId)
                    .toList();

            if (amount > 0) {
                if (eligible.isEmpty() && !pots.isEmpty()) {
                    // Only folded players reached this high; those chips belong to the
                    // last pot anybody can still win.
                    PotInfo last = pots.remove(pots.size() - 1);
                    pots.add(new PotInfo(last.amount() + amount, last.eligiblePlayerIds()));
                } else {
                    pots.add(new PotInfo(amount, eligible.isEmpty() ? inHandIds : eligible));
                }
            }
            previousLevel = level;
        }

        int deadMoney = game.getCurrentPot() - pots.stream().mapToInt(PotInfo::amount).sum();
        if (pots.isEmpty()) {
            pots.add(new PotInfo(Math.max(0, game.getCurrentPot()), inHandIds));
        } else if (deadMoney != 0) {
            PotInfo main = pots.remove(0);
            pots.add(0, new PotInfo(main.amount() + deadMoney, main.eligiblePlayerIds()));
        }
        return pots;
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

    private record PotInfo(int amount, List<UUID> eligiblePlayerIds) {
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
     * <p>Allowed whenever the seat is empty of chips, mid-hand included: the player is not
     * in that hand anyway, and is dealt in from the next one.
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
        int min = game.getBigBlind() * MIN_REFILL_BIG_BLINDS;
        int max = game.getBigBlind() * MAX_REFILL_BIG_BLINDS;
        if (amount < min || amount > max) {
            throw new IllegalArgumentException("Refill must be between " + min + " and " + max);
        }

        // Refilling is coming back: it ends away mode whichever way the seat got there.
        player.setChips(amount);
        player.setAway(false);
        player.setRefillDeadline(null);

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
        } else if (player.getChips() > 0) {
            player.setRefillDeadline(null);
        }

        Game saved = gameRepository.save(game);
        notificationService.broadcastGameUpdate(saved);
        logger.info("{} {} at table {}", player.getName(), away ? "sat out" : "is back", gameId);
        return saved;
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
     * Shows one or both hole cards to the table after the hand is over.
     *
     * @param cards bit 0 for the first card, bit 1 for the second; added to any already shown
     */
    @CacheEvict(value = "games", key = "#gameId")
    public Game showCards(UUID gameId, UUID playerId, int cards) {
        Game game = findGameById(gameId);
        Player player = findPlayerInGame(game, playerId);

        if (!game.isFinished()) {
            throw new IllegalStateException("Cards can only be shown once the hand is over");
        }
        if (player.getHand().isEmpty()) {
            throw new IllegalStateException("You have no cards to show");
        }
        int allCards = (1 << player.getHand().size()) - 1;
        if ((cards & allCards) == 0) {
            throw new IllegalArgumentException("Choose a card to show");
        }

        player.setShownCards(player.getShownCards() | (cards & allCards));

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
        game.setMaxSeats(Math.max(MIN_SEATS_PER_TABLE, Math.min(MAX_SEATS_PER_TABLE, seats)));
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
        Game game = findGameById(gameId);
        boolean midHand = game.getTableStatus() == TableStatus.RUNNING && !game.isFinished();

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
        Game game = findGameById(gameId);
        requireBetweenHands(game);

        Player seat = game.getPlayers().stream()
                .filter(p -> userId.equals(p.getUserId()))
                .findFirst()
                .orElseThrow(() -> new NoSuchElementException("Player is not seated at this table"));
        seat.setChips(seat.getChips() + chips);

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
