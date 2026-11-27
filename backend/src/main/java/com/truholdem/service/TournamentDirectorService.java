package com.truholdem.service;

import com.truholdem.domain.event.TournamentCompleted;
import com.truholdem.domain.event.TournamentLevelAdvanced;
import com.truholdem.domain.event.TournamentPlayerEliminated;
import com.truholdem.domain.event.TournamentStarted;
import com.truholdem.domain.event.TournamentTableCreated;
import com.truholdem.domain.event.TournamentTablesRebalanced;
import com.truholdem.model.BlindLevel;
import com.truholdem.model.Game;
import com.truholdem.model.Player;
import com.truholdem.model.RegistrationStatus;
import com.truholdem.model.TableStatus;
import com.truholdem.model.Tournament;
import com.truholdem.model.TournamentRegistration;
import com.truholdem.model.TournamentStandings;
import com.truholdem.model.TournamentStatus;
import com.truholdem.model.TournamentTable;
import com.truholdem.model.TournamentWaitlistEntry;
import com.truholdem.repository.GameRepository;
import com.truholdem.repository.TournamentRepository;
import com.truholdem.repository.TournamentTableRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Runs tournaments: the tournament director.
 *
 * <p>Every second it looks at each tournament in play and does what a floor would do:
 *
 * <ul>
 *   <li><b>The clock.</b> Moves through levels and breaks on their exact boundaries. A new
 *       level is applied to each table from its next hand. Time the server was down is
 *       given back (see {@link Tournament#advanceClock}).</li>
 *   <li><b>Settling hands.</b> When a table's hand is over it copies the stacks (and time
 *       banks) into the entries and records, for anyone who busted, how they went out: the
 *       hand's end time, their stack at its start, the table and hand, and the hand-for-hand
 *       round. A busted player is offered a rebuy while that is still possible.</li>
 *   <li><b>Places and prizes.</b> Once no entries, re-entries, rebuys or add-ons can come,
 *       the field is final: the entry count, prize pool and payouts are frozen and every
 *       entry out is placed from its record (see {@link TournamentStandings}) -- never by the
 *       order tables are processed in. Entries out after that are placed at once.</li>
 *   <li><b>Tables.</b> Breaks a table as soon as the others can take its players and keeps
 *       the rest within one player of each other, moving the player who would be big blind
 *       next into the worst seat at the short table. When the field fits one table, every
 *       table finishes its hand and the final table is formed by a fresh seat draw.</li>
 *   <li><b>Hand for hand.</b> One off the money in a multi-table tournament, every table
 *       plays a single hand and waits for the others before the next is dealt.</li>
 *   <li><b>Dealing.</b> Deals each table its next hand a set time after its last one ended.</li>
 * </ul>
 *
 * <p>Each tournament is processed in its own transaction holding its row lock in the
 * database, so a failure at one tournament cannot stop the others, and two server instances
 * never process the same tournament at once: the second waits, then finds the work done.
 * Nothing the director needs between rounds is kept in memory.
 *
 * <p>Players are only ever moved, and stacks only ever changed, at tables that are between
 * hands. Absent players are never removed -- in a tournament your chips stay in play, and are
 * blinded away, until you come back or bust.
 */
@Service
public class TournamentDirectorService {

    private static final Logger log = LoggerFactory.getLogger(TournamentDirectorService.class);
    private static final SecureRandom SEAT_DRAW = new SecureRandom();

    private final TournamentRepository tournamentRepository;
    private final TournamentTableRepository tableRepository;
    private final GameRepository gameRepository;
    private final PokerGameService pokerGameService;
    private final TournamentEvents events;
    private final TournamentLocks locks;
    private final TransactionTemplate transaction;
    private final int dealDelaySeconds;
    private final int rebuyWindowSeconds;
    private final Duration clockStall;

    /** The last chip-count mismatch logged per tournament, so a persisting one is logged once. */
    private final Map<UUID, Long> loggedMismatch = new ConcurrentHashMap<>();

    public TournamentDirectorService(TournamentRepository tournamentRepository,
                                     TournamentTableRepository tableRepository,
                                     GameRepository gameRepository,
                                     PokerGameService pokerGameService,
                                     TournamentEvents events,
                                     TournamentLocks locks,
                                     PlatformTransactionManager transactionManager,
                                     @Value("${app.tournament.deal-delay-seconds:5}") int dealDelaySeconds,
                                     @Value("${app.tournament.rebuy-window-seconds:30}") int rebuyWindowSeconds,
                                     @Value("${app.tournament.clock-stall-seconds:15}") int clockStallSeconds) {
        this.tournamentRepository = tournamentRepository;
        this.tableRepository = tableRepository;
        this.gameRepository = gameRepository;
        this.pokerGameService = pokerGameService;
        this.events = events;
        this.locks = locks;
        this.transaction = new TransactionTemplate(transactionManager);
        this.dealDelaySeconds = dealDelaySeconds;
        this.rebuyWindowSeconds = rebuyWindowSeconds;
        this.clockStall = Duration.ofSeconds(Math.max(2, clockStallSeconds));
    }

    @Scheduled(fixedDelayString = "${app.tournament.tick-ms:1000}",
               initialDelayString = "${app.tournament.initial-delay-ms:3000}")
    public void tick() {
        Instant now = Instant.now();
        List<UUID> ids = new ArrayList<>(tournamentRepository.findIdsInProgress());
        ids.addAll(tournamentRepository.findIdsDueToStart(now));

        for (UUID id : ids) {
            try {
                processTournament(id);
            } catch (Exception e) {
                // One tournament in trouble must not stop the clock for every other one.
                log.warn("Tournament director failed for tournament {}: {}", id, e.getMessage(), e);
            }
        }
    }

    /** Does one round of the director's work for one tournament. */
    public void processTournament(UUID tournamentId) {
        locks.run(tournamentId, () -> transaction.executeWithoutResult(status -> process(tournamentId)));
    }

    // =====================================================================
    // One round
    // =====================================================================

    private void process(UUID tournamentId) {
        Tournament t = tournamentRepository.findByIdForUpdate(tournamentId).orElse(null);
        if (t == null) {
            return;
        }
        Instant now = Instant.now();

        if (t.getStatus() == TournamentStatus.REGISTERING) {
            startIfDue(t, now);
            return;
        }
        if (!t.getStatus().isInProgress()) {
            return;
        }

        runClock(t, now);

        Map<UUID, Game> games = loadGames(t);
        List<Bust> busts = new ArrayList<>();

        // Hand for hand, a round is only over when every table has finished its hand, and
        // everybody busted in it is settled together.
        boolean everyTableBetweenHands = t.getActiveTables().stream()
                .allMatch(table -> isBetweenHands(games.get(table.getId())));
        if (!t.isHandForHand() || everyTableBetweenHands) {
            for (TournamentTable table : t.getActiveTables()) {
                settleHand(t, table, games.get(table.getId()), busts, now);
            }
        }
        expireRebuyOffers(t, now, busts);
        resolveBusts(t, games, busts, now);

        if (t.getPlayersRemaining() <= 2) {
            closeLateRegistration(t, "heads-up");
        }
        finalizeAndPlace(t, now, false);

        if (t.getPlayersRemaining() <= 1) {
            finish(t, now);
            return;
        }

        Set<UUID> noDeal = new HashSet<>();
        seatPlayersWithoutATable(t, games);
        putPendingChipsInPlay(t, games);
        rebalanceTables(t, games, noDeal);
        updateHandForHand(t);

        boolean lateRegWasOpen = t.getStatus() == TournamentStatus.LATE_REGISTRATION;
        t.refreshPlayingStatus(t.getActiveTables().size());
        if (lateRegWasOpen && t.getStatus() != TournamentStatus.LATE_REGISTRATION
                && t.getStatus().isPlayable() && !t.isLateRegistrationOpen()) {
            events.notice(t, "LATE_REGISTRATION_CLOSED", Map.of("level", t.getCurrentLevel()));
        }
        finalizeAndPlace(t, now, false);

        checkChips(t, games);
        dealReadyTables(t, games, now, noDeal);
        tournamentRepository.save(t);
    }

    // =====================================================================
    // Starting and finishing
    // =====================================================================

    private void startIfDue(Tournament t, Instant now) {
        if (t.getScheduledStartTime() == null || now.isBefore(t.getScheduledStartTime())) {
            return;
        }
        if (t.canStart()) {
            start(t);
        } else {
            cancel(t, "Not enough players had registered by the start time");
        }
    }

    /**
     * Starts a tournament: opens as many tables as the field needs, seats everybody at
     * random, and lets the clock run. Called inside the caller's transaction, holding the
     * tournament's lock.
     */
    public void start(Tournament t) {
        t.start();

        List<TournamentRegistration> players = new ArrayList<>(t.getRegistrations());
        Collections.shuffle(players, SEAT_DRAW);

        int seats = t.getSeatsPerTable();
        int tableCount = Math.max(1, (int) Math.ceil(players.size() / (double) seats));
        BlindLevel level = t.getCurrentBlindLevel();

        List<TournamentTable> tables = new ArrayList<>();
        List<List<Integer>> freeSeats = new ArrayList<>();
        for (int i = 0; i < tableCount; i++) {
            TournamentTable table = openTable(t);
            Game game = pokerGameService.createTournamentTable(t.getId(), tableName(t, table), seats,
                    level.getSmallBlind(), level.getBigBlind(), level.getAnte());
            table.setGameId(game.getId());
            tables.add(table);

            List<Integer> seatNumbers = new ArrayList<>();
            for (int s = 0; s < seats; s++) {
                seatNumbers.add(s);
            }
            Collections.shuffle(seatNumbers, SEAT_DRAW);
            freeSeats.add(seatNumbers);
        }

        // Dealt round the tables like cards, so they start as even as possible.
        for (int i = 0; i < players.size(); i++) {
            int tableIndex = i % tableCount;
            TournamentRegistration reg = players.get(i);
            TournamentTable table = tables.get(tableIndex);
            int seat = freeSeats.get(tableIndex).remove(0);
            pokerGameService.seatTournamentPlayer(table.getGameId(), reg.getPlayerId(), reg.getPlayerName(),
                    reg.getCurrentChips(), seat, reg.getTimeBankSeconds());
            table.seatPlayer(reg.getPlayerId());
        }

        List<TournamentWaitlistEntry> leftWaiting = t.clearWaitlist();

        Tournament saved = tournamentRepository.save(t);
        saved.refreshPlayingStatus(saved.getActiveTables().size());

        events.publish(saved, new TournamentStarted(saved.getId(), saved.getRegistrations().size(),
                saved.getActiveTables().size(), saved.getPrizePool()));
        for (TournamentTable table : saved.getActiveTables()) {
            events.publish(saved, new TournamentTableCreated(saved.getId(), table.getId(), table.getTableNumber(),
                    table.getPlayerIds(), table.isFinalTable()));
            for (UUID playerId : table.getPlayerIds()) {
                saved.findRegistration(playerId).ifPresent(reg -> events.notifyPlayer(saved, reg.getPlayerName(),
                        "TOURNAMENT_STARTED", Map.of("tableNumber", table.getTableNumber(),
                                "gameId", String.valueOf(table.getGameId()))));
            }
        }
        for (TournamentWaitlistEntry waiting : leftWaiting) {
            events.notifyPlayer(saved, waiting.getPlayerName(), "WAITLIST_CLOSED", Map.of());
        }
        log.info("Tournament {} started: {} players at {} tables",
                saved.getId(), saved.getRegistrations().size(), tableCount);
    }

    /** Calls a tournament off and closes its tables. Nobody is paid. */
    public void cancel(Tournament t, String reason) {
        t.cancel();
        for (TournamentTable table : t.getActiveTables()) {
            closeTable(table);
        }
        tournamentRepository.save(t);
        events.notice(t, "TOURNAMENT_CANCELLED", Map.of("reason", reason));
        for (TournamentRegistration reg : t.getRegistrations()) {
            events.notifyPlayer(t, reg.getPlayerName(), "TOURNAMENT_CANCELLED", Map.of("reason", reason));
        }
        log.info("Tournament {} cancelled: {}", t.getId(), reason);
    }

    private void finish(Tournament t, Instant now) {
        finalizeAndPlace(t, now, true);
        TournamentRegistration winner = t.completeWithWinner();
        for (TournamentTable table : t.getActiveTables()) {
            closeTable(table);
        }
        tournamentRepository.save(t);

        List<TournamentCompleted.FinishResult> top = t.getRegistrations().stream()
                .filter(r -> r.getFinishPosition() != null)
                .sorted(Comparator.comparingInt(TournamentRegistration::getFinishPosition))
                .limit(10)
                .map(r -> new TournamentCompleted.FinishResult(
                        r.getFinishPosition(), r.getPlayerId(), r.getPlayerName(), r.getPrizeWon()))
                .toList();
        Duration duration = t.getStartTime() != null
                ? Duration.between(t.getStartTime(), Instant.now())
                : Duration.ZERO;

        events.publish(t, new TournamentCompleted(t.getId(), winner.getPlayerId(), winner.getPlayerName(),
                t.getPrizePool(), t.getEntryCount(), t.getCurrentLevel(), duration, top));
        events.notifyPlayer(t, winner.getPlayerName(), "YOUR_RESULT",
                Map.of("position", 1, "prize", winner.getPrizeWon(), "entryNumber", winner.getEntryNumber()));
        log.info("Tournament {} won by {} ({}); prizes awarded {} of {}", t.getId(), winner.getPlayerName(),
                winner.getPrizeWon(), t.getPrizesAwarded(), t.getPrizePool());
    }

    private void closeTable(TournamentTable table) {
        table.close();
        if (table.getGameId() != null) {
            gameRepository.findById(table.getGameId())
                    .ifPresent(g -> pokerGameService.closeTournamentTable(g.getId()));
        }
    }

    // =====================================================================
    // Clock
    // =====================================================================

    private void runClock(Tournament t, Instant now) {
        for (Tournament.ClockChange change : t.advanceClock(now, clockStall)) {
            switch (change.kind()) {
                case LEVEL_UP -> {
                    t.refreshPlayingStatus(t.getActiveTables().size());
                    publishLevel(t);
                }
                case BREAK_STARTED -> {
                    Map<String, Object> data = new HashMap<>();
                    data.put("afterLevel", change.level());
                    data.put("breakEndsAt", String.valueOf(t.getBreakEndsAt()));
                    data.put("secondsLeft", t.getSecondsLeftInBreak(now));
                    data.put("addOnAvailable", t.isAddOnWindowOpen());
                    events.notice(t, "BREAK_STARTED", data);
                }
                case BREAK_ENDED -> {
                    t.refreshPlayingStatus(t.getActiveTables().size());
                    events.notice(t, "BREAK_ENDED", Map.of("level", t.getCurrentLevel()));
                    publishLevel(t);
                }
                case DOWNTIME_RECOVERED -> {
                    log.warn("Tournament {}: the clock was stopped for {}s (server down?); time given back",
                            t.getId(), change.downtime().getSeconds());
                    events.notice(t, "CLOCK_RESUMED", Map.of("downtimeSeconds", change.downtime().getSeconds()));
                }
            }
        }
    }

    private void publishLevel(Tournament t) {
        BlindLevel level = t.getCurrentBlindLevel();
        events.publish(t, new TournamentLevelAdvanced(t.getId(), t.getCurrentLevel(), level.getSmallBlind(),
                level.getBigBlind(), level.getAnte(), t.getPlayersRemaining()));
    }

    // =====================================================================
    // Settling hands and busts
    // =====================================================================

    /** A player who has run out of chips, and whether they were seated when they did. */
    private record Bust(TournamentRegistration registration, List<UUID> eliminators, boolean seated) {
    }

    /** Copies a finished hand's stacks into the entries and collects (and records) the busted. */
    private void settleHand(Tournament t, TournamentTable table, Game game, List<Bust> busts, Instant now) {
        if (game == null || !isBetweenHands(game) || !game.isFinished()
                || game.getHandNumber() <= table.getLastSettledHand()) {
            return;
        }
        Instant endedAt = game.getHandEndedAt() != null ? game.getHandEndedAt() : now;
        Integer round = table.getDealtRound() > 0 ? table.getDealtRound() : null;

        Map<UUID, UUID> userBySeatId = game.getPlayers().stream()
                .filter(p -> p.getUserId() != null)
                .collect(Collectors.toMap(Player::getId, Player::getUserId, (a, b) -> a));
        List<UUID> winners = game.getWinnerIds().stream()
                .map(userBySeatId::get)
                .filter(java.util.Objects::nonNull)
                .toList();

        for (Player seat : game.getPlayers()) {
            if (seat.getUserId() == null) {
                continue;
            }
            Optional<TournamentRegistration> reg = t.findRegistration(seat.getUserId());
            if (reg.isEmpty() || !reg.get().isActive() || reg.get().isAwaitingRebuy()) {
                continue;
            }
            reg.get().setHandStartChips(seat.getHandStartChips());
            reg.get().updateChips(seat.getChips());
            reg.get().setTimeBankSeconds(seat.getTimeBankSeconds());

            // Chips already bought but not yet on the table mean they are not out.
            if (seat.getChips() <= 0 && reg.get().getPendingChips() <= 0) {
                reg.get().recordBust(endedAt, seat.getHandStartChips(), table.getId(), game.getHandNumber(), round);
                List<UUID> knockedOutBy = winners.stream()
                        .filter(w -> !w.equals(seat.getUserId()))
                        .toList();
                busts.add(new Bust(reg.get(), knockedOutBy, true));
            }
        }
        table.settledHand(game.getHandNumber());
    }

    /** Players whose rebuy offer has run out -- by time, or because the rebuy period ended. */
    private void expireRebuyOffers(Tournament t, Instant now, List<Bust> busts) {
        for (TournamentRegistration reg : t.getRegistrations()) {
            if (!reg.isAwaitingRebuy()) {
                continue;
            }
            boolean timedOut = reg.getRebuyDeadline() != null && !now.isBefore(reg.getRebuyDeadline());
            if (timedOut || !reg.canRebuy()) {
                busts.add(new Bust(reg, List.of(), false));
            }
        }
    }

    /**
     * Takes the busted out of play: offered a rebuy if one is available, otherwise out. Out
     * entries are placed later, from their records, once the field is final.
     */
    private void resolveBusts(Tournament t, Map<UUID, Game> games, List<Bust> busts, Instant now) {
        for (Bust bust : busts) {
            TournamentRegistration reg = bust.registration();
            if (bust.seated()) {
                unseat(t, reg.getPlayerId(), games);
                if (reg.canRebuy()) {
                    Instant deadline = now.plusSeconds(rebuyWindowSeconds);
                    reg.awaitRebuy(deadline);
                    Map<String, Object> data = Map.of(
                            "playerId", reg.getPlayerId(),
                            "playerName", reg.getPlayerName(),
                            "deadline", deadline.toString(),
                            "secondsLeft", rebuyWindowSeconds);
                    events.notice(t, "REBUY_OFFERED", data);
                    events.notifyPlayer(t, reg.getPlayerName(), "REBUY_OFFERED", data);
                    continue;
                }
            }
            t.eliminate(reg);
            Map<String, Object> data = new HashMap<>();
            data.put("playerId", reg.getPlayerId());
            data.put("playerName", reg.getPlayerName());
            data.put("entryNumber", reg.getEntryNumber());
            data.put("playersRemaining", t.getPlayersRemaining());
            if (!bust.eliminators().isEmpty()) {
                data.put("eliminatedBy", bust.eliminators().get(0));
            }
            events.notice(t, "PLAYER_BUSTED", data);
            boolean canReenter = t.reentryProblem(reg.getPlayerId(), now).isEmpty();
            events.notifyPlayer(t, reg.getPlayerName(), "BUSTED",
                    Map.of("canReenter", canReenter, "placePending", !t.isFieldFinalized()));
            log.info("Tournament {}: {} (entry {}) is out", t.getId(), reg.getPlayerName(), reg.getEntryNumber());
        }
    }

    /**
     * Freezes the field once nothing more can be added (or now, when {@code force} -- the
     * tournament is ending), and places every entry out that has no place yet.
     */
    private void finalizeAndPlace(Tournament t, Instant now, boolean force) {
        if (!t.isFieldFinalized() && (force || t.isFieldFinal())) {
            t.finalizeField(now);
            Map<String, Object> data = new HashMap<>();
            data.put("entries", t.getFinalEntries());
            data.put("prizePool", t.getPrizePool());
            data.put("payouts", t.getPayoutStructure());
            events.notice(t, "FIELD_FINAL", data);
            log.info("Tournament {}: field final at {} entries, prize pool {}", t.getId(), t.getFinalEntries(),
                    t.getPrizePool());
        }
        for (TournamentStandings.Placement placed : t.assignPlaces()) {
            TournamentRegistration reg = placed.entry();
            events.publish(t, new TournamentPlayerEliminated(t.getId(), reg.getPlayerId(), reg.getPlayerName(),
                    placed.position(), reg.getPrizeWon(), t.getPlayersRemaining(), null));
            events.notifyPlayer(t, reg.getPlayerName(), "YOUR_RESULT", Map.of(
                    "position", placed.position(), "prize", reg.getPrizeWon(),
                    "entryNumber", reg.getEntryNumber(),
                    "disqualified", reg.getStatus() == RegistrationStatus.DISQUALIFIED));
        }
    }

    private void closeLateRegistration(Tournament t, String reason) {
        if (t.isLateRegistrationOpen()) {
            t.closeLateRegistration();
            events.notice(t, "LATE_REGISTRATION_CLOSED", Map.of("level", t.getCurrentLevel(), "reason", reason));
        }
    }

    // =====================================================================
    // Seating
    // =====================================================================

    /**
     * Seats players who are in the tournament but at no table: late registrations,
     * re-entries, and players back in after a rebuy. They go to the shortest table, in its
     * worst seat; if every table is full, a new one is opened. Not while the final table is
     * being formed: they are seated at it once it is.
     */
    private void seatPlayersWithoutATable(Tournament t, Map<UUID, Game> games) {
        if (t.isFinalTablePending()) {
            return;
        }
        for (TournamentRegistration reg : t.getRegistrations()) {
            if (reg.getStatus() != RegistrationStatus.PLAYING || t.findTableOf(reg.getPlayerId()).isPresent()) {
                continue;
            }
            reg.takePendingChips();
            if (reg.getCurrentChips() <= 0) {
                continue;
            }

            TournamentTable table = t.getActiveTables().stream()
                    .filter(tt -> !tt.isFull())
                    .min(Comparator.comparingInt(TournamentTable::getPlayerCount))
                    .orElseGet(() -> openExtraTable(t, games));
            Game game = games.get(table.getId());

            pokerGameService.seatTournamentPlayer(game.getId(), reg.getPlayerId(), reg.getPlayerName(),
                    reg.getCurrentChips(), TournamentSeating.worstFreeSeat(game), reg.getTimeBankSeconds());
            table.seatPlayer(reg.getPlayerId());

            Map<String, Object> data = Map.of(
                    "playerId", reg.getPlayerId(),
                    "playerName", reg.getPlayerName(),
                    "tableId", table.getId(),
                    "tableNumber", table.getTableNumber(),
                    "gameId", String.valueOf(table.getGameId()));
            events.notice(t, "PLAYER_SEATED", data);
            events.notifyPlayer(t, reg.getPlayerName(), "SEATED", data);
        }
    }

    private TournamentTable openExtraTable(Tournament t, Map<UUID, Game> games) {
        TournamentTable table = openTable(t);
        BlindLevel level = t.getCurrentBlindLevel();
        Game game = pokerGameService.createTournamentTable(t.getId(), tableName(t, table), t.getSeatsPerTable(),
                level.getSmallBlind(), level.getBigBlind(), level.getAnte());
        table.setGameId(game.getId());
        games.put(table.getId(), game);
        events.publish(t, new TournamentTableCreated(t.getId(), table.getId(), table.getTableNumber(),
                table.getPlayerIds(), false));
        return table;
    }

    /** Puts chips bought by rebuy or add-on on the table, at tables between hands. */
    private void putPendingChipsInPlay(Tournament t, Map<UUID, Game> games) {
        for (TournamentRegistration reg : t.getRegistrations()) {
            if (reg.getPendingChips() <= 0 || reg.getStatus() != RegistrationStatus.PLAYING) {
                continue;
            }
            Optional<TournamentTable> table = t.findTableOf(reg.getPlayerId());
            if (table.isEmpty()) {
                continue;
            }
            Game game = games.get(table.get().getId());
            if (!isBetweenHands(game)) {
                continue;
            }
            int chips = reg.takePendingChips();
            pokerGameService.addTournamentChips(game.getId(), reg.getPlayerId(), chips);
        }
    }

    // =====================================================================
    // Balancing and the final table
    // =====================================================================

    private void rebalanceTables(Tournament t, Map<UUID, Game> games, Set<UUID> noDeal) {
        List<TournamentTable> active = new ArrayList<>(t.getActiveTables());
        if (active.isEmpty()) {
            return;
        }
        int seated = active.stream().mapToInt(TournamentTable::getPlayerCount).sum();
        int needed = Math.max(1, (int) Math.ceil(seated / (double) t.getSeatsPerTable()));

        // The field fits one table: every table finishes its hand, then the final table is drawn.
        if (active.size() > 1 && needed == 1) {
            closeLateRegistration(t, "final table");
            if (!t.isFinalTablePending()) {
                t.setFinalTablePending(true);
                events.notice(t, "FINAL_TABLE_PENDING", Map.of("playersRemaining", t.getPlayersRemaining()));
            }
            if (active.stream().allMatch(table -> isBetweenHands(games.get(table.getId())))) {
                formFinalTable(t, games, active);
            } else {
                active.forEach(table -> noDeal.add(table.getId()));
            }
            return;
        }
        if (t.isFinalTablePending()) {
            // The field grew again (a rebuy back in) before the final table formed.
            t.setFinalTablePending(false);
        }

        List<TournamentTablesRebalanced.PlayerMove> moves = new ArrayList<>();
        List<UUID> closed = new ArrayList<>();

        // Break tables the others can now absorb: the shortest first, the highest-numbered
        // of equally short ones.
        while (active.size() > needed) {
            TournamentTable victim = active.stream()
                    .min(Comparator.comparingInt(TournamentTable::getPlayerCount)
                            .thenComparing(TournamentTable::getTableNumber, Comparator.reverseOrder()))
                    .orElseThrow();
            if (!isBetweenHands(games.get(victim.getId()))) {
                noDeal.add(victim.getId());
                break;
            }
            for (UUID playerId : new ArrayList<>(victim.getPlayerIds())) {
                TournamentTable destination = active.stream()
                        .filter(tt -> tt != victim && !tt.isFull())
                        .min(Comparator.comparingInt(TournamentTable::getPlayerCount))
                        .orElse(null);
                if (destination == null) {
                    break;
                }
                movePlayer(t, playerId, victim, destination, games, moves);
            }
            if (victim.getPlayerCount() > 0) {
                break;
            }
            closeTable(victim);
            closed.add(victim.getId());
            active.remove(victim);
        }

        // Balance what is left to within one player.
        for (int guard = 0; guard < 50 && active.size() > 1; guard++) {
            active.sort(Comparator.comparingInt(TournamentTable::getPlayerCount));
            TournamentTable shortest = active.get(0);
            TournamentTable longest = active.get(active.size() - 1);
            if (longest.getPlayerCount() - shortest.getPlayerCount() <= 1) {
                break;
            }
            Game from = games.get(longest.getId());
            if (!isBetweenHands(from)) {
                break;
            }
            UUID mover = TournamentSeating.nextBigBlind(from)
                    .filter(longest::hasPlayer)
                    .orElse(longest.getPlayerIds().get(longest.getPlayerCount() - 1));
            movePlayer(t, mover, longest, shortest, games, moves);
        }

        if (!moves.isEmpty() || !closed.isEmpty()) {
            events.publish(t, new TournamentTablesRebalanced(t.getId(), active.size(), moves, closed, false));
        }
    }

    /**
     * Forms the final table: every remaining player draws a new seat at a fresh table, whose
     * first button is drawn too. Every other table is closed.
     */
    private void formFinalTable(Tournament t, Map<UUID, Game> games, List<TournamentTable> active) {
        record Seated(UUID playerId, String name, int chips, int timeBank, UUID fromTableId, int fromTableNumber) {
        }
        List<Seated> players = new ArrayList<>();
        for (TournamentTable table : active) {
            Game game = games.get(table.getId());
            for (UUID playerId : new ArrayList<>(table.getPlayerIds())) {
                TournamentRegistration reg = t.findRegistration(playerId).orElseThrow();
                int bank = seatAt(game, playerId).map(Player::getTimeBankSeconds).orElse(reg.getTimeBankSeconds());
                int chips = pokerGameService.unseatTournamentPlayer(game.getId(), playerId);
                table.removePlayer(playerId);
                players.add(new Seated(playerId, reg.getPlayerName(), chips, bank, table.getId(), table.getTableNumber()));
            }
        }
        List<UUID> closed = new ArrayList<>();
        for (TournamentTable table : active) {
            closeTable(table);
            closed.add(table.getId());
        }

        TournamentTable finalTable = openTable(t);
        BlindLevel level = t.getCurrentBlindLevel();
        Game game = pokerGameService.createTournamentTable(t.getId(), t.getName() + " · Final table",
                t.getSeatsPerTable(), level.getSmallBlind(), level.getBigBlind(), level.getAnte());
        finalTable.setGameId(game.getId());
        finalTable.markFinalTable();
        games.put(finalTable.getId(), game);

        Collections.shuffle(players, SEAT_DRAW);
        List<Integer> seats = new ArrayList<>();
        for (int s = 0; s < t.getSeatsPerTable(); s++) {
            seats.add(s);
        }
        Collections.shuffle(seats, SEAT_DRAW);
        List<TournamentTablesRebalanced.PlayerMove> moves = new ArrayList<>();
        for (int i = 0; i < players.size(); i++) {
            Seated p = players.get(i);
            pokerGameService.seatTournamentPlayer(game.getId(), p.playerId(), p.name(), p.chips(), seats.get(i),
                    p.timeBank());
            finalTable.seatPlayer(p.playerId());
            t.findRegistration(p.playerId()).ifPresent(r -> {
                r.setTimeBankSeconds(p.timeBank());
                r.updateChips(p.chips());
            });
            moves.add(new TournamentTablesRebalanced.PlayerMove(p.playerId(), p.name(), p.fromTableId(),
                    p.fromTableNumber(), finalTable.getId(), finalTable.getTableNumber()));
        }
        t.setFinalTablePending(false);

        events.publish(t, new TournamentTableCreated(t.getId(), finalTable.getId(), finalTable.getTableNumber(),
                finalTable.getPlayerIds(), true));
        events.publish(t, new TournamentTablesRebalanced(t.getId(), 1, moves, closed, true));
        // Its own event, numbered after the rebalance: a client that has seen a number ignores
        // anything carrying it again, so it cannot share the rebalance's.
        events.notice(t, "FINAL_TABLE_REACHED", Map.of("activeTableCount", 1,
                "tableNumber", finalTable.getTableNumber(), "players", players.size()));
        for (Seated p : players) {
            events.notifyPlayer(t, p.name(), "MOVED", Map.of(
                    "toTableNumber", finalTable.getTableNumber(), "finalTable", true,
                    "gameId", String.valueOf(game.getId())));
        }
        log.info("Tournament {}: final table formed with {} players (seats redrawn)", t.getId(), players.size());
    }

    private void movePlayer(Tournament t, UUID playerId, TournamentTable from, TournamentTable to,
                            Map<UUID, Game> games, List<TournamentTablesRebalanced.PlayerMove> moves) {
        TournamentRegistration reg = t.findRegistration(playerId).orElseThrow();
        Game fromGame = games.get(from.getId());
        Game toGame = games.get(to.getId());

        int bank = seatAt(fromGame, playerId).map(Player::getTimeBankSeconds).orElse(reg.getTimeBankSeconds());
        int chips = pokerGameService.unseatTournamentPlayer(fromGame.getId(), playerId);
        from.removePlayer(playerId);

        pokerGameService.seatTournamentPlayer(toGame.getId(), playerId, reg.getPlayerName(), chips,
                TournamentSeating.worstFreeSeat(toGame), bank);
        to.seatPlayer(playerId);
        reg.setTimeBankSeconds(bank);

        moves.add(new TournamentTablesRebalanced.PlayerMove(playerId, reg.getPlayerName(), from.getId(),
                from.getTableNumber(), to.getId(), to.getTableNumber()));
        events.notifyPlayer(t, reg.getPlayerName(), "MOVED", Map.of(
                "fromTableNumber", from.getTableNumber(), "toTableNumber", to.getTableNumber(),
                "finalTable", false, "gameId", String.valueOf(to.getGameId())));
        log.debug("Tournament {}: moved {} from table {} to table {}",
                t.getId(), reg.getPlayerName(), from.getTableNumber(), to.getTableNumber());
    }

    private void unseat(Tournament t, UUID playerId, Map<UUID, Game> games) {
        t.findTableOf(playerId).ifPresent(table -> {
            Game game = games.get(table.getId());
            if (game != null) {
                pokerGameService.unseatTournamentPlayer(game.getId(), playerId);
            }
            table.removePlayer(playerId);
        });
    }

    private static Optional<Player> seatAt(Game game, UUID userId) {
        if (game == null) {
            return Optional.empty();
        }
        return game.getPlayers().stream().filter(p -> userId.equals(p.getUserId())).findFirst();
    }

    // =====================================================================
    // Hand for hand, and dealing
    // =====================================================================

    private void updateHandForHand(Tournament t) {
        boolean multiTable = t.getActiveTables().size() > 1;
        boolean onTheBubble = t.getPlayersRemaining() == t.getPaidPositions() + 1;
        boolean shouldBe = multiTable && onTheBubble && !t.isLateRegistrationOpen();
        if (shouldBe != t.isHandForHand()) {
            t.setHandForHand(shouldBe);
            events.notice(t, "HAND_FOR_HAND", Map.of("active", shouldBe, "playersRemaining", t.getPlayersRemaining()));
        }
    }

    private void dealReadyTables(Tournament t, Map<UUID, Game> games, Instant now, Set<UUID> noDeal) {
        if (!t.getStatus().isPlayable() || t.isFinalTablePending()) {
            return;
        }
        BlindLevel level = t.getCurrentBlindLevel();
        List<TournamentTable> active = t.getActiveTables();

        if (t.isHandForHand()) {
            // Every table deals together, once every one of them is ready.
            boolean allReady = active.stream().allMatch(table -> isReadyToDeal(table, games.get(table.getId()))
                    && waitedLongEnough(table, games.get(table.getId()), now));
            if (!allReady) {
                return;
            }
            int round = t.nextHandForHandRound();
            for (TournamentTable table : active) {
                Game game = games.get(table.getId());
                if (pokerGameService.readyPlayerCount(game) >= 2) {
                    table.setDealtRound(round);
                    pokerGameService.startTournamentHand(game.getId(), level.getSmallBlind(),
                            level.getBigBlind(), level.getAnte());
                }
            }
            return;
        }

        for (TournamentTable table : active) {
            Game game = games.get(table.getId());
            if (noDeal.contains(table.getId()) || !isReadyToDeal(table, game)) {
                continue;
            }
            if (pokerGameService.readyPlayerCount(game) < 2 || !waitedLongEnough(table, game, now)) {
                continue;
            }
            table.setDealtRound(0);
            pokerGameService.startTournamentHand(game.getId(), level.getSmallBlind(),
                    level.getBigBlind(), level.getAnte());
        }
    }

    /** Between hands, and its last hand settled. */
    private boolean isReadyToDeal(TournamentTable table, Game game) {
        if (!isBetweenHands(game)) {
            return false;
        }
        return !game.isFinished() || game.getHandNumber() <= table.getLastSettledHand();
    }

    /**
     * The pause before a deal, so the last hand's result can be read: counted from when that
     * hand ended (stored with the table), or from when a new table was opened.
     */
    private boolean waitedLongEnough(TournamentTable table, Game game, Instant now) {
        Instant since = game.getHandEndedAt() != null ? game.getHandEndedAt() : table.getCreatedAt();
        return since == null || !now.isBefore(since.plusSeconds(dealDelaySeconds));
    }

    // =====================================================================
    // Integrity
    // =====================================================================

    /**
     * Every chip the tournament has sold must be somewhere: on a table (stacks and pots),
     * bought and waiting, or with a player not yet seated. A mismatch is logged (once while it
     * lasts) for an administrator to look at.
     */
    private void checkChips(Tournament t, Map<UUID, Game> games) {
        long expected = t.getExpectedChipsInPlay();
        long actual = chipsAccountedFor(t, games);
        if (expected != actual) {
            Long last = loggedMismatch.put(t.getId(), actual - expected);
            if (last == null || last != actual - expected) {
                log.error("Tournament {}: chips accounted for {} but {} sold (difference {})",
                        t.getId(), actual, expected, actual - expected);
            }
        } else {
            loggedMismatch.remove(t.getId());
        }
    }

    /** The chips found: at the active tables, pending, and with active entries not seated. */
    public static long chipsAccountedFor(Tournament t, Map<UUID, Game> games) {
        long total = 0;
        Set<UUID> seated = new HashSet<>();
        for (TournamentTable table : t.getActiveTables()) {
            Game game = games.get(table.getId());
            if (game == null) {
                continue;
            }
            total += game.getCurrentPot();
            for (Player p : game.getPlayers()) {
                total += p.getChips();
                if (p.getUserId() != null) {
                    seated.add(p.getUserId());
                }
            }
        }
        for (TournamentRegistration reg : t.getRegistrations()) {
            if (!reg.isActive()) {
                continue;
            }
            total += reg.getPendingChips();
            if (!seated.contains(reg.getPlayerId())) {
                total += reg.getCurrentChips();
            }
        }
        if (t.getStatus() == TournamentStatus.COMPLETED) {
            return t.getExpectedChipsInPlay();
        }
        return total;
    }

    // =====================================================================
    // Helpers
    // =====================================================================

    public Map<UUID, Game> loadGames(Tournament t) {
        Map<UUID, Game> games = new LinkedHashMap<>();
        for (TournamentTable table : t.getActiveTables()) {
            if (table.getGameId() != null) {
                gameRepository.findById(table.getGameId()).ifPresent(g -> games.put(table.getId(), g));
            }
        }
        return games;
    }

    /**
     * Opens a table and persists it straight away, so the instance in hand is the managed
     * one with its id. Saving the tournament instead would merge it, which hands back a
     * managed copy of a new table and leaves the one in hand detached and id-less.
     */
    private TournamentTable openTable(Tournament t) {
        return tableRepository.save(t.openTable());
    }

    private static boolean isBetweenHands(Game game) {
        return game != null && game.getTableStatus() == TableStatus.WAITING;
    }

    private static String tableName(Tournament t, TournamentTable table) {
        return t.getName() + " · Table " + table.getTableNumber();
    }
}
