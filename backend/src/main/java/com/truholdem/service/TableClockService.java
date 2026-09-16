package com.truholdem.service;

import com.truholdem.model.Game;
import com.truholdem.model.GamePhase;
import com.truholdem.model.Player;
import com.truholdem.model.PlayerAction;
import com.truholdem.model.TableStatus;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Keeps multiplayer tables moving without anyone having to press anything.
 *
 * <p>Two jobs, both of which only a server can do:
 *
 * <ul>
 *   <li><b>Dealing.</b> A table with two or more players seated deals itself a hand after
 *       a short pause, and keeps dealing after each one finishes. The pause exists so the
 *       result of the previous hand is readable, and so a second player joining has a
 *       moment to settle before cards come out.</li>
 *   <li><b>The turn clock.</b> Each turn has a deadline. When it passes, the table acts
 *       for that seat: check if the action is free, fold if there is a bet to answer.
 *       A browser-side clock cannot do this -- the one case it most needs to cover is a
 *       player whose browser is gone -- so it belongs here.</li>
 * </ul>
 *
 * <p>Deadlines are held in memory, so a restart simply restarts the clocks rather than
 * timing anybody out. They are keyed by a turn's identity rather than a timestamp column,
 * which keeps this out of the hot path of every action. With more than one server
 * instance this would need to move into the database or a lock, since each instance would
 * otherwise run its own clock over the same tables.
 */
@Service
public class TableClockService {

    private static final Logger logger = LoggerFactory.getLogger(TableClockService.class);

    private final PokerGameService pokerGameService;
    private final TablePresenceService presenceService;
    private final int turnSeconds;
    private final int dealDelaySeconds;
    private final int absentSeconds;

    /** Deadline for the turn currently in front of each table. */
    private final Map<UUID, TurnDeadline> turnDeadlines = new ConcurrentHashMap<>();

    /** When each waiting table first had enough players to deal. */
    private final Map<UUID, Instant> readySince = new ConcurrentHashMap<>();

    public TableClockService(
            PokerGameService pokerGameService,
            TablePresenceService presenceService,
            @Value("${app.table.turn-seconds:30}") int turnSeconds,
            @Value("${app.table.deal-delay-seconds:5}") int dealDelaySeconds,
            @Value("${app.table.absent-seconds:180}") int absentSeconds) {
        this.pokerGameService = pokerGameService;
        this.presenceService = presenceService;
        this.turnSeconds = turnSeconds;
        this.dealDelaySeconds = dealDelaySeconds;
        this.absentSeconds = absentSeconds;
    }

    /**
     * Identifies one particular turn.
     *
     * <p>Comparing this rather than storing a timestamp on the game means the clock
     * restarts exactly when the action genuinely moves to someone else, and not when an
     * unrelated field on the game changes.
     */
    private record TurnDeadline(int handNumber, GamePhase phase, int playerIndex, Instant expiresAt) {
        boolean isSameTurn(Game game) {
            return handNumber == game.getHandNumber()
                    && phase == game.getPhase()
                    && playerIndex == game.getCurrentPlayerIndex();
        }
    }

    @Scheduled(fixedDelayString = "${app.table.tick-ms:1000}")
    public void tick() {
        for (Game table : pokerGameService.listTables()) {
            try {
                // Freeing a seat changes whose turn it is and how many players are left,
                // and the copy of the table held here is now stale. Pick it up fresh on
                // the next tick rather than reasoning about it from out-of-date state.
                if (releaseAbsentSeats(table)) {
                    continue;
                }

                if (table.getTableStatus() == TableStatus.RUNNING) {
                    readySince.remove(table.getId());
                    enforceTurnClock(table);
                } else {
                    turnDeadlines.remove(table.getId());
                    dealWhenReady(table);
                }
            } catch (Exception e) {
                // One misbehaving table must not stop the clock for every other table.
                logger.warn("Table clock failed for table {}: {}", table.getId(), e.getMessage());
            }
        }
    }

    /**
     * Frees seats whose player is no longer there.
     *
     * <p>A seat is only given up when every sign of life has stopped: no open table page
     * holding a socket to this table, and no HTTP check-in for the whole grace period.
     * Holding a dead seat open is what lets a table deal hand after hand to somebody who
     * will never act -- but taking a live one costs a real player their seat and their
     * stack, which is much the worse mistake, so both signals have to agree and the grace
     * period is generous enough to ride out a reload, a reconnect or a network drop.
     *
     * @return whether any seat was freed, which makes the caller's copy of the table stale
     */
    private boolean releaseAbsentSeats(Game table) {
        List<Player> absent = table.getPlayers().stream()
                .filter(p -> !p.isLeaving())
                .filter(p -> !presenceService.isWatching(table.getId(), p.getName()))
                .filter(p -> presenceService.silenceFor(table.getId(), p.getId()).getSeconds() >= absentSeconds)
                .toList();

        for (Player player : absent) {
            logger.info("Seat {} at table {} has no open page and has not checked in for {}s -- releasing it",
                    player.getName(), table.getId(), absentSeconds);
            pokerGameService.leaveTable(table.getId(), player.getId());
        }

        return !absent.isEmpty();
    }

    /**
     * Deals a table that has been sitting with enough players for long enough.
     *
     * <p>The wait is what puts a readable gap between hands: the table returns to WAITING
     * the moment a hand is settled, so the countdown below starts from the end of the
     * previous hand and the result stays on screen for the whole of it.
     */
    private void dealWhenReady(Game table) {
        UUID tableId = table.getId();

        // Nobody plays a hand alone. Seats on the way out and busted stacks are not
        // players the table can deal to, so they do not count towards the two it needs.
        int ready = pokerGameService.readyPlayerCount(table);
        if (ready < 2) {
            readySince.remove(tableId);
            return;
        }

        Instant since = readySince.computeIfAbsent(tableId, id -> Instant.now());
        if (Duration.between(since, Instant.now()).getSeconds() < dealDelaySeconds) {
            return;
        }

        readySince.remove(tableId);
        pokerGameService.startTableHand(tableId);
        logger.info("Table {} dealt automatically with {} players", tableId, ready);
    }

    /** Acts for a seat whose time has run out. */
    private void enforceTurnClock(Game table) {
        Player current = table.getCurrentPlayer();
        if (current == null || table.isFinished() || current.isFolded() || current.isAllIn()) {
            turnDeadlines.remove(table.getId());
            return;
        }

        TurnDeadline deadline = turnDeadlines.get(table.getId());
        if (deadline == null || !deadline.isSameTurn(table)) {
            // The action has moved; start this seat's clock.
            turnDeadlines.put(table.getId(), new TurnDeadline(
                    table.getHandNumber(),
                    table.getPhase(),
                    table.getCurrentPlayerIndex(),
                    Instant.now().plusSeconds(turnSeconds)));
            return;
        }

        if (Instant.now().isBefore(deadline.expiresAt())) {
            return;
        }

        turnDeadlines.remove(table.getId());

        // Checking is free, so time out into a check rather than throwing away a hand
        // that costs nothing to keep. Facing a bet there is nothing to do but fold.
        boolean canCheck = table.getCurrentBet() - current.getBetAmount() <= 0;
        PlayerAction action = canCheck ? PlayerAction.CHECK : PlayerAction.FOLD;

        logger.info("Turn clock expired for {} at table {}: auto-{}",
                current.getName(), table.getId(), action);

        pokerGameService.playerAct(table.getId(), current.getId(), action, 0);
    }
}
