package com.truholdem.service;

import com.truholdem.model.Game;
import com.truholdem.model.Player;
import com.truholdem.model.PlayerAction;
import com.truholdem.model.TableSession;
import com.truholdem.model.TableStatus;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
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
 * <p>The deadline itself lives on the table, set by whoever hands the action to a seat.
 * It used to be held here in memory, keyed by a turn's identity, which meant only this
 * class knew when a turn ran out -- so every client drew its timer bar from the moment it
 * happened to hear the action had moved, and two people watching the same turn saw two
 * different amounts of time left. One deadline on the table is a single fact everybody
 * can be told, and it survives a restart and a second server instance into the bargain.
 */
@Service
public class TableClockService {

    private static final Logger logger = LoggerFactory.getLogger(TableClockService.class);

    private final PokerGameService pokerGameService;
    private final TablePresenceService presenceService;
    private final int dealDelaySeconds;
    private final int absentSeconds;

    /** When each waiting table first had enough players to deal. */
    private final Map<UUID, Instant> readySince = new ConcurrentHashMap<>();

    /** When each table still showing a finished hand first found it could not deal. */
    private final Map<UUID, Instant> idleSince = new ConcurrentHashMap<>();

    public TableClockService(
            PokerGameService pokerGameService,
            TablePresenceService presenceService,
            @Value("${app.table.deal-delay-seconds:5}") int dealDelaySeconds,
            @Value("${app.table.absent-seconds:180}") int absentSeconds) {
        this.pokerGameService = pokerGameService;
        this.presenceService = presenceService;
        this.dealDelaySeconds = dealDelaySeconds;
        this.absentSeconds = absentSeconds;
    }

    /** Administrators' settings; not wired in clocks built by hand (unit tests). */
    private PlatformSettingsService settings;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setSettings(PlatformSettingsService settings) {
        this.settings = settings;
    }

    /**
     * How long a seat with no page open and no check-in is held: the administrators' setting when
     * there is one, otherwise the server's configured {@code app.table.absent-seconds}.
     */
    private int absentSeconds() {
        if (settings != null) {
            String set = settings.getCached(com.truholdem.model.SettingKey.CASH_ABSENT_SECONDS);
            if (set != null && !set.isBlank()) {
                return Integer.parseInt(set);
            }
        }
        return absentSeconds;
    }

    /**
     * After a restart, gives every seat that was on the clock its full time again, starting
     * now. A turn whose deadline passed while the server was down was never really the
     * player's to use; timing it out on the first tick would check or fold for players who
     * did nothing wrong. Everything else about an interrupted hand -- cards, bets, pot,
     * whose turn it is, a runout's next street -- is in the database and simply carries on.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void resumeAfterRestart() {
        Instant now = Instant.now();
        for (Game table : pokerGameService.listLiveTables()) {
            try {
                Instant deadline = table.getTurnEndsAt();
                if (table.isHandInProgress() && deadline != null && deadline.isBefore(now)) {
                    int seconds = table.isStraddleOpen() ? Game.STRADDLE_SECONDS : table.getTurnSeconds();
                    pokerGameService.startTurnClock(table.getId(), seconds);
                    logger.info("Table {} resumed after a restart: the seat on the clock has {}s again",
                            table.getId(), seconds);
                }
            } catch (Exception e) {
                logger.warn("Could not resume table {} after a restart: {}", table.getId(), e.getMessage());
            }
        }
    }

    @Scheduled(fixedDelayString = "${app.table.tick-ms:1000}")
    public void tick() {
        for (Game table : pokerGameService.listLiveTables()) {
            try {
                // A tournament table is dealt by the tournament director, and its seats are
                // never freed for absence: a tournament player who walks away stays in and
                // is blinded off (TDA rule 30). Only the turn clock applies to it.
                if (table.isTournamentTable()) {
                    if (table.getTableStatus() == TableStatus.RUNNING) {
                        runOutOrEnforceTurnClock(table);
                    }
                    continue;
                }

                // Freeing a seat changes whose turn it is and how many players are left,
                // and the copy of the table held here is now stale. Pick it up fresh on
                // the next tick rather than reasoning about it from out-of-date state.
                if (releaseAbsentSeats(table) || releaseUnrefilledSeats(table)) {
                    continue;
                }

                if (table.getTableStatus() == TableStatus.RUNNING) {
                    readySince.remove(table.getId());
                    idleSince.remove(table.getId());
                    runOutOrEnforceTurnClock(table);
                } else if (!table.isHandInProgress() && table.getPlayers().stream().anyMatch(Player::isLeaving)) {
                    // Seats given up during the last hand: their stacks go back to their players now,
                    // rather than waiting for a next hand that may never come.
                    pokerGameService.releaseDepartedSeats(table.getId());
                } else {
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
                .filter(p -> presenceService.silenceFor(table.getId(), p.getId()).getSeconds() >= absentSeconds())
                .toList();

        for (Player player : absent) {
            logger.info("Seat {} at table {} has no open page and has not checked in for {}s -- releasing it",
                    player.getName(), table.getId(), absentSeconds());
            pokerGameService.leaveTable(table.getId(), player.getId(), TableSession.EndReason.ABSENT);
        }

        return !absent.isEmpty();
    }

    /**
     * Gives up seats whose away-mode countdown ran out: a player who sat out and did not
     * come back, or a busted stack that was not refilled.
     *
     * @return whether any seat was given up, which makes the caller's copy stale
     */
    private boolean releaseUnrefilledSeats(Game table) {
        Instant now = Instant.now();
        List<Player> expired = table.getPlayers().stream()
                .filter(p -> !p.isLeaving())
                .filter(p -> p.isAway() || p.getChips() <= 0)
                .filter(p -> p.getRefillDeadline() != null && !now.isBefore(p.getRefillDeadline()))
                .toList();

        for (Player player : expired) {
            logger.info("Seat {} at table {} stayed away past its countdown -- releasing it",
                    player.getName(), table.getId());
            pokerGameService.leaveTable(table.getId(), player.getId(), TableSession.EndReason.AWAY_EXPIRED);
        }

        return !expired.isEmpty();
    }

    /**
     * During an all-in runout, deals the next street when its pause is up; otherwise
     * holds the seat on the clock to its deadline.
     */
    private void runOutOrEnforceTurnClock(Game table) {
        // The players all in are choosing to run the board once or twice: closed when one of
        // them says once or the last of them answers, or when their time is up.
        if (table.isRunItDecisionOpen()) {
            if (table.isRunItDecided() || !Instant.now().isBefore(table.getRunItDeadline())) {
                pokerGameService.closeRunItDecision(table.getId());
            }
            return;
        }
        if (table.getRunoutNextAt() != null) {
            if (!Instant.now().isBefore(table.getRunoutNextAt())) {
                pokerGameService.advanceRunout(table.getId());
            }
            return;
        }
        enforceTurnClock(table);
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
            clearWhenIdle(table);
            return;
        }
        idleSince.remove(tableId);

        Instant since = readySince.computeIfAbsent(tableId, id -> Instant.now());
        if (Duration.between(since, Instant.now()).getSeconds() < dealDelaySeconds) {
            return;
        }

        readySince.remove(tableId);
        pokerGameService.startTableHand(tableId);
        logger.info("Table {} dealt automatically with {} players", tableId, ready);
    }

    /**
     * Takes the last hand's board down once the usual pause is over and no next hand is
     * coming, so a table nobody can deal at reads as waiting rather than as a hand frozen
     * on its flop.
     */
    private void clearWhenIdle(Game table) {
        UUID tableId = table.getId();
        if (!table.hasLeftoverHand()) {
            idleSince.remove(tableId);
            return;
        }

        Instant since = idleSince.computeIfAbsent(tableId, id -> Instant.now());
        if (Duration.between(since, Instant.now()).getSeconds() < dealDelaySeconds) {
            return;
        }

        idleSince.remove(tableId);
        pokerGameService.clearFinishedHand(tableId);
    }

    /** Acts for a seat whose time has run out. */
    private void enforceTurnClock(Game table) {
        Player current = table.getCurrentPlayer();
        if (table.isFinished()) {
            return;
        }
        // A straddle decision is on its own short clock, and running out of it declines.
        if (table.isStraddleOpen()) {
            Instant deadline = table.getTurnEndsAt();
            if (deadline == null || !Instant.now().isBefore(deadline)) {
                pokerGameService.straddleTimedOut(table.getId());
            }
            return;
        }
        if (current == null || !current.canAct()) {
            // Nobody who can act is being asked to, and no board is being run out.
            pokerGameService.passTurnOn(table.getId());
            return;
        }

        Instant deadline = table.getTurnEndsAt();
        if (deadline == null) {
            // A turn with no deadline: a table that was mid-hand when this version was
            // deployed, or a path that moved the action without setting one. Give the
            // seat its full time from now rather than timing it out immediately.
            pokerGameService.startTurnClock(table.getId(), table.getTurnSeconds());
            return;
        }

        if (Instant.now().isBefore(deadline)) {
            return;
        }

        // A tournament seat with time bank left draws on it now, before the clock acts for it.
        // (Not a seat that is away -- two timeouts running -- which gets the short clock.)
        if (table.isTournamentTable() && !current.isUsingTimeBank() && current.getTimeBankSeconds() > 0
                && pokerGameService.startTimeBank(table.getId(), current.getId(), table.getActionSequence())) {
            return;
        }

        // Checking is free, so time out into a check rather than throwing away a hand
        // that costs nothing to keep. Facing a bet there is nothing to do but fold.
        boolean canCheck = table.getCurrentBet() - current.getBetAmount() <= 0;
        PlayerAction action = canCheck ? PlayerAction.CHECK : PlayerAction.FOLD;

        logger.info("Turn clock expired for {} at table {}: auto-{}",
                current.getName(), table.getId(), action);

        // With the sequence this tick saw: if the player acted in the meantime the table has
        // moved on, and the timeout is refused rather than applied on top of their action.
        pokerGameService.playerActOnTimeout(table.getId(), current.getId(), action, table.getActionSequence());
    }
}
