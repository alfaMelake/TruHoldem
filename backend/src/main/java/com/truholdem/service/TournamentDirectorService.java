package com.truholdem.service;

import com.truholdem.domain.event.TournamentCompleted;
import com.truholdem.domain.event.TournamentEvent;
import com.truholdem.domain.event.TournamentLevelAdvanced;
import com.truholdem.domain.event.TournamentNotice;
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
import com.truholdem.model.TournamentTable;
import com.truholdem.model.TournamentType;
import com.truholdem.repository.GameRepository;
import com.truholdem.repository.TournamentRepository;
import com.truholdem.repository.TournamentTableRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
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
 *   <li><b>The clock.</b> Moves to the next level when time is up, and takes the breaks.
 *       A new level is applied to each table from its next hand (TDA rule 23).</li>
 *   <li><b>Settling hands.</b> When a table's hand is over it copies the stacks into the
 *       standings and deals with anyone who busted: offered a rebuy while that is still
 *       possible, otherwise eliminated. Players who bust in the same hand are ranked by
 *       the stack they started it with, and tie -- sharing the prizes for the places they
 *       cover -- when those were equal, or when they busted on the same hand-for-hand
 *       hand at different tables (TDA RP-8).</li>
 *   <li><b>Tables.</b> Breaks a table as soon as the others can absorb its players, and
 *       keeps the rest within one player of each other by moving the player who would be
 *       big blind next into the worst seat at the short table (TDA rule 11).</li>
 *   <li><b>Hand for hand.</b> One off the money in a multi-table tournament, every table
 *       plays a single hand and waits for the others before the next is dealt.</li>
 *   <li><b>Dealing.</b> Deals each table its next hand after a short pause.</li>
 * </ul>
 *
 * <p>Players are only ever moved, and stacks only ever changed, at tables that are between
 * hands: a hand in progress keeps positions in its seat list, and nothing may shift them.
 * Absent players are never removed -- in a tournament your chips stay in play, and are
 * blinded away, until you come back or bust (TDA rule 30).
 *
 * <p>Each tournament is processed under its {@link TournamentLocks lock} and in its own
 * transaction, so a failure at one tournament cannot stop the others.
 */
@Service
public class TournamentDirectorService {

    private static final Logger log = LoggerFactory.getLogger(TournamentDirectorService.class);

    private final TournamentRepository tournamentRepository;
    private final TournamentTableRepository tableRepository;
    private final GameRepository gameRepository;
    private final PokerGameService pokerGameService;
    private final ApplicationEventPublisher eventPublisher;
    private final TournamentLocks locks;
    private final TransactionTemplate transaction;
    private final int dealDelaySeconds;
    private final int rebuyWindowSeconds;

    /** When each table (by game id) became ready for its next hand. */
    private final Map<UUID, Instant> readySince = new ConcurrentHashMap<>();

    /** Tables waiting for their current hand to end so they can be broken up. */
    private final Set<UUID> tablesToBreak = ConcurrentHashMap.newKeySet();

    public TournamentDirectorService(TournamentRepository tournamentRepository,
                              TournamentTableRepository tableRepository,
                              GameRepository gameRepository,
                              PokerGameService pokerGameService,
                              ApplicationEventPublisher eventPublisher,
                              TournamentLocks locks,
                              PlatformTransactionManager transactionManager,
                              @Value("${app.tournament.deal-delay-seconds:5}") int dealDelaySeconds,
                              @Value("${app.tournament.rebuy-window-seconds:30}") int rebuyWindowSeconds) {
        this.tournamentRepository = tournamentRepository;
        this.tableRepository = tableRepository;
        this.gameRepository = gameRepository;
        this.pokerGameService = pokerGameService;
        this.eventPublisher = eventPublisher;
        this.locks = locks;
        this.transaction = new TransactionTemplate(transactionManager);
        this.dealDelaySeconds = dealDelaySeconds;
        this.rebuyWindowSeconds = rebuyWindowSeconds;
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
        Tournament t = tournamentRepository.findById(tournamentId).orElse(null);
        if (t == null) {
            return;
        }
        Instant now = Instant.now();

        if (t.getStatus() == com.truholdem.model.TournamentStatus.REGISTERING) {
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
                settleHand(t, table, games.get(table.getId()), busts);
            }
        }
        expireRebuyOffers(t, now, busts);
        resolveBusts(t, games, busts);

        if (t.getPlayersRemaining() <= 1) {
            finish(t, games);
            return;
        }

        seatPlayersWithoutATable(t, games);
        putPendingChipsInPlay(t, games);
        rebalanceTables(t, games);
        updateHandForHand(t);

        boolean lateRegWasOpen = t.getStatus() == com.truholdem.model.TournamentStatus.LATE_REGISTRATION;
        t.refreshPlayingStatus(t.getActiveTables().size());
        if (lateRegWasOpen && t.getStatus() != com.truholdem.model.TournamentStatus.LATE_REGISTRATION
                && t.getStatus().isPlayable()) {
            notice(t, "LATE_REGISTRATION_CLOSED", Map.of("level", t.getCurrentLevel()));
        }

        dealReadyTables(t, games, now);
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
     * random (TDA rule 7), and lets the clock run. Called inside the caller's transaction.
     */
    public void start(Tournament t) {
        t.start();

        List<TournamentRegistration> players = new ArrayList<>(t.getRegistrations());
        Collections.shuffle(players);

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
            Collections.shuffle(seatNumbers);
            freeSeats.add(seatNumbers);
        }

        // Dealt round the tables like cards, so they start as even as possible.
        for (int i = 0; i < players.size(); i++) {
            int tableIndex = i % tableCount;
            TournamentRegistration reg = players.get(i);
            TournamentTable table = tables.get(tableIndex);
            int seat = freeSeats.get(tableIndex).remove(0);
            pokerGameService.seatTournamentPlayer(table.getGameId(), reg.getPlayerId(), reg.getPlayerName(),
                    reg.getCurrentChips(), seat);
            table.seatPlayer(reg.getPlayerId());
        }

        Tournament saved = tournamentRepository.save(t);
        saved.refreshPlayingStatus(saved.getActiveTables().size());

        publish(new TournamentStarted(saved.getId(), saved.getRegistrations().size(),
                saved.getActiveTables().size(), saved.getPrizePool()));
        for (TournamentTable table : saved.getActiveTables()) {
            publish(new TournamentTableCreated(saved.getId(), table.getId(), table.getTableNumber(),
                    table.getPlayerIds(), table.isFinalTable()));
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
        notice(t, "TOURNAMENT_CANCELLED", Map.of("reason", reason));
        log.info("Tournament {} cancelled: {}", t.getId(), reason);
    }

    private void finish(Tournament t, Map<UUID, Game> games) {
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

        publish(new TournamentCompleted(t.getId(), winner.getPlayerId(), winner.getPlayerName(),
                t.getPrizePool(), t.getRegistrations().size(), t.getCurrentLevel(), duration, top));
        log.info("Tournament {} won by {} ({})", t.getId(), winner.getPlayerName(), winner.getPrizeWon());
    }

    private void closeTable(TournamentTable table) {
        table.close();
        tablesToBreak.remove(table.getId());
        if (table.getGameId() != null) {
            readySince.remove(table.getGameId());
            gameRepository.findById(table.getGameId())
                    .ifPresent(g -> pokerGameService.closeTournamentTable(g.getId()));
        }
    }

    // =====================================================================
    // Clock
    // =====================================================================

    private void runClock(Tournament t, Instant now) {
        int activeTables = t.getActiveTables().size();

        if (t.isLevelOver(now)) {
            int finished = t.getCurrentLevel();
            if (t.isBreakAfterLevel(finished)) {
                t.startBreak();
                Map<String, Object> data = new HashMap<>();
                data.put("afterLevel", finished);
                data.put("breakEndsAt", t.getBreakEndsAt().toString());
                data.put("secondsLeft", t.getSecondsLeftInBreak(now));
                data.put("addOnAvailable", t.isAddOnWindowOpen());
                notice(t, "BREAK_STARTED", data);
            } else {
                t.advanceLevel();
                t.refreshPlayingStatus(activeTables);
                publishLevel(t);
            }
        } else if (t.isBreakOver(now)) {
            t.endBreak(activeTables);
            notice(t, "BREAK_ENDED", Map.of("level", t.getCurrentLevel()));
            publishLevel(t);
        }
    }

    private void publishLevel(Tournament t) {
        BlindLevel level = t.getCurrentBlindLevel();
        publish(new TournamentLevelAdvanced(t.getId(), t.getCurrentLevel(), level.getSmallBlind(),
                level.getBigBlind(), level.getAnte(), t.getPlayersRemaining()));
    }

    // =====================================================================
    // Settling hands and busts
    // =====================================================================

    /** A player who has run out of chips, and what is needed to place them. */
    private record Bust(TournamentRegistration registration, int startStack, UUID tableId,
                        List<UUID> eliminators, boolean seated) {
    }

    /** Copies a finished hand's stacks into the standings and collects the busted. */
    private void settleHand(Tournament t, TournamentTable table, Game game, List<Bust> busts) {
        if (game == null || !isBetweenHands(game) || !game.isFinished()
                || game.getHandNumber() <= table.getLastSettledHand()) {
            return;
        }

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

            // Chips already bought but not yet on the table mean they are not out.
            if (seat.getChips() <= 0 && reg.get().getPendingChips() <= 0) {
                List<UUID> knockedOutBy = winners.stream()
                        .filter(w -> !w.equals(seat.getUserId()))
                        .toList();
                busts.add(new Bust(reg.get(), seat.getHandStartChips(), table.getId(), knockedOutBy, true));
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
                busts.add(new Bust(reg, 0, null, List.of(), false));
            }
        }
    }

    private void resolveBusts(Tournament t, Map<UUID, Game> games, List<Bust> busts) {
        if (busts.isEmpty()) {
            return;
        }

        List<Bust> eliminated = new ArrayList<>();
        for (Bust bust : busts) {
            TournamentRegistration reg = bust.registration();
            if (bust.seated()) {
                unseat(t, reg.getPlayerId(), games);
                if (reg.canRebuy()) {
                    Instant deadline = Instant.now().plusSeconds(rebuyWindowSeconds);
                    reg.awaitRebuy(deadline);
                    notice(t, "REBUY_OFFERED", Map.of(
                            "playerId", reg.getPlayerId(),
                            "playerName", reg.getPlayerName(),
                            "deadline", deadline.toString(),
                            "secondsLeft", rebuyWindowSeconds));
                    continue;
                }
            }
            eliminated.add(bust);
        }
        if (eliminated.isEmpty()) {
            return;
        }

        // Group players busted together. Hand for hand, everybody busted on the round
        // finishes together; otherwise each table's hand is its own group, and players
        // whose rebuy offers ran out together are another.
        Map<Object, List<Bust>> groups = new LinkedHashMap<>();
        boolean handForHand = t.isHandForHand();
        for (Bust bust : eliminated) {
            Object key = handForHand ? "round" : (bust.tableId() != null ? bust.tableId() : "rebuy-expired");
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(bust);
        }
        for (List<Bust> group : groups.values()) {
            eliminateTogether(t, group, handForHand && group.stream().map(Bust::tableId).distinct().count() > 1);
        }
    }

    /**
     * Places players who went out at the same moment. The bigger starting stack finishes
     * higher; players who cannot be separated tie, and share the prizes for the places
     * they cover between them.
     */
    private void eliminateTogether(Tournament t, List<Bust> group, boolean allTie) {
        List<Bust> ordered = new ArrayList<>(group);
        ordered.sort(Comparator.comparingInt(Bust::startStack).reversed());

        List<List<Bust>> tiers = new ArrayList<>();
        if (allTie) {
            tiers.add(ordered);
        } else {
            for (Bust bust : ordered) {
                List<Bust> last = tiers.isEmpty() ? null : tiers.get(tiers.size() - 1);
                if (last != null && last.get(0).startStack() == bust.startStack()) {
                    last.add(bust);
                } else {
                    List<Bust> tier = new ArrayList<>();
                    tier.add(bust);
                    tiers.add(tier);
                }
            }
        }

        int position = t.getPlayersRemaining() - group.size() + 1;
        for (List<Bust> tier : tiers) {
            int prizeTotal = 0;
            for (int p = position; p < position + tier.size(); p++) {
                prizeTotal += t.calculatePrizeForPosition(p);
            }
            int share = prizeTotal / tier.size();
            int oddChips = prizeTotal % tier.size();

            for (int i = 0; i < tier.size(); i++) {
                Bust bust = tier.get(i);
                TournamentRegistration reg = bust.registration();
                int prize = share + (i == 0 ? oddChips : 0);

                payBounty(t, reg, bust.eliminators(), group);
                t.eliminatePlayer(reg.getPlayerId(), position, prize);

                UUID knockedOutBy = bust.eliminators().isEmpty() ? null : bust.eliminators().get(0);
                publish(new TournamentPlayerEliminated(t.getId(), reg.getPlayerId(), reg.getPlayerName(),
                        position, prize, t.getPlayersRemaining(), knockedOutBy));
                log.info("Tournament {}: {} finished {} (prize {})",
                        t.getId(), reg.getPlayerName(), position, prize);
            }
            position += tier.size();
        }
    }

    /** In a knockout tournament, the bounty on a busted player goes to whoever won their chips. */
    private void payBounty(Tournament t, TournamentRegistration busted, List<UUID> eliminators, List<Bust> group) {
        if (t.getTournamentType() != TournamentType.BOUNTY || busted.getBountyValue() <= 0) {
            return;
        }
        Set<UUID> alsoOut = group.stream().map(b -> b.registration().getPlayerId()).collect(Collectors.toSet());
        List<UUID> collectors = eliminators.stream()
                .filter(id -> !alsoOut.contains(id))
                .filter(id -> t.findRegistration(id).map(TournamentRegistration::isActive).orElse(false))
                .toList();
        if (collectors.isEmpty()) {
            return;
        }
        int share = busted.getBountyValue() / collectors.size();
        int odd = busted.getBountyValue() % collectors.size();
        for (int i = 0; i < collectors.size(); i++) {
            t.recordBounty(collectors.get(i), share + (i == 0 ? odd : 0));
        }
    }

    // =====================================================================
    // Seating
    // =====================================================================

    /**
     * Seats players who are in the tournament but at no table: late registrations, and
     * players back in after a rebuy. They go to the shortest table, in its worst seat; if
     * every table is full, a new one is opened.
     */
    private void seatPlayersWithoutATable(Tournament t, Map<UUID, Game> games) {
        for (TournamentRegistration reg : t.getRegistrations()) {
            if (reg.getStatus() != RegistrationStatus.PLAYING || t.findTableOf(reg.getPlayerId()).isPresent()) {
                continue;
            }
            reg.takePendingChips();
            if (reg.getCurrentChips() <= 0) {
                continue;
            }

            TournamentTable table = t.getActiveTables().stream()
                    .filter(tt -> !tt.isFull() && !tablesToBreak.contains(tt.getId()))
                    .min(Comparator.comparingInt(TournamentTable::getPlayerCount))
                    .orElseGet(() -> openExtraTable(t, games));
            Game game = games.get(table.getId());

            pokerGameService.seatTournamentPlayer(game.getId(), reg.getPlayerId(), reg.getPlayerName(),
                    reg.getCurrentChips(), TournamentSeating.worstFreeSeat(game));
            table.seatPlayer(reg.getPlayerId());

            notice(t, "PLAYER_SEATED", Map.of(
                    "playerId", reg.getPlayerId(),
                    "playerName", reg.getPlayerName(),
                    "tableId", table.getId(),
                    "tableNumber", table.getTableNumber()));
        }
    }

    private TournamentTable openExtraTable(Tournament t, Map<UUID, Game> games) {
        TournamentTable table = openTable(t);
        BlindLevel level = t.getCurrentBlindLevel();
        Game game = pokerGameService.createTournamentTable(t.getId(), tableName(t, table), t.getSeatsPerTable(),
                level.getSmallBlind(), level.getBigBlind(), level.getAnte());
        table.setGameId(game.getId());
        games.put(table.getId(), game);
        publish(new TournamentTableCreated(t.getId(), table.getId(), table.getTableNumber(),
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
    // Balancing
    // =====================================================================

    private void rebalanceTables(Tournament t, Map<UUID, Game> games) {
        List<TournamentTable> active = new ArrayList<>(t.getActiveTables());
        if (active.isEmpty()) {
            return;
        }
        List<TournamentTablesRebalanced.PlayerMove> moves = new ArrayList<>();
        List<UUID> closed = new ArrayList<>();
        // Decided afresh each round: a table waiting to be broken may no longer need to be.
        active.forEach(table -> tablesToBreak.remove(table.getId()));

        int seated = active.stream().mapToInt(TournamentTable::getPlayerCount).sum();
        int needed = Math.max(1, (int) Math.ceil(seated / (double) t.getSeatsPerTable()));

        // Break tables the others can now absorb: the shortest first, the highest-numbered
        // of equally short ones.
        while (active.size() > needed) {
            TournamentTable victim = active.stream()
                    .min(Comparator.comparingInt(TournamentTable::getPlayerCount)
                            .thenComparing(TournamentTable::getTableNumber, Comparator.reverseOrder()))
                    .orElseThrow();
            if (!isBetweenHands(games.get(victim.getId()))) {
                tablesToBreak.add(victim.getId());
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

        boolean finalTable = false;
        if (active.size() == 1 && t.getTables().size() > 1 && !active.get(0).isFinalTable()) {
            active.get(0).markFinalTable();
            finalTable = true;
        }

        if (!moves.isEmpty() || !closed.isEmpty() || finalTable) {
            publish(new TournamentTablesRebalanced(t.getId(), active.size(), moves, closed, finalTable));
        }
    }

    private void movePlayer(Tournament t, UUID playerId, TournamentTable from, TournamentTable to,
                            Map<UUID, Game> games, List<TournamentTablesRebalanced.PlayerMove> moves) {
        TournamentRegistration reg = t.findRegistration(playerId).orElseThrow();
        Game fromGame = games.get(from.getId());
        Game toGame = games.get(to.getId());

        int chips = pokerGameService.unseatTournamentPlayer(fromGame.getId(), playerId);
        from.removePlayer(playerId);

        pokerGameService.seatTournamentPlayer(toGame.getId(), playerId, reg.getPlayerName(), chips,
                TournamentSeating.worstFreeSeat(toGame));
        to.seatPlayer(playerId);

        moves.add(new TournamentTablesRebalanced.PlayerMove(playerId, from.getId(), to.getId()));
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

    // =====================================================================
    // Hand for hand, and dealing
    // =====================================================================

    private void updateHandForHand(Tournament t) {
        boolean multiTable = t.getActiveTables().size() > 1;
        boolean onTheBubble = t.getPlayersRemaining() == t.getPaidPositions() + 1;
        boolean shouldBe = multiTable && onTheBubble && !t.isLateRegistrationOpen();
        if (shouldBe != t.isHandForHand()) {
            t.setHandForHand(shouldBe);
            notice(t, "HAND_FOR_HAND", Map.of("active", shouldBe, "playersRemaining", t.getPlayersRemaining()));
        }
    }

    private void dealReadyTables(Tournament t, Map<UUID, Game> games, Instant now) {
        if (!t.getStatus().isPlayable()) {
            return;
        }
        BlindLevel level = t.getCurrentBlindLevel();
        List<TournamentTable> active = t.getActiveTables();

        if (t.isHandForHand()) {
            // Every table deals together, once every one of them is ready.
            boolean allReady = active.stream().allMatch(table -> isReadyToDeal(table, games.get(table.getId())));
            if (!allReady || !waitedLongEnough(t.getId(), now)) {
                return;
            }
            for (TournamentTable table : active) {
                Game game = games.get(table.getId());
                if (pokerGameService.readyPlayerCount(game) >= 2) {
                    pokerGameService.startTournamentHand(game.getId(), level.getSmallBlind(),
                            level.getBigBlind(), level.getAnte());
                }
            }
            return;
        }

        for (TournamentTable table : active) {
            Game game = games.get(table.getId());
            if (tablesToBreak.contains(table.getId()) || !isReadyToDeal(table, game)) {
                continue;
            }
            if (pokerGameService.readyPlayerCount(game) < 2) {
                readySince.remove(game.getId());
                continue;
            }
            if (!waitedLongEnough(game.getId(), now)) {
                continue;
            }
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

    /** The pause before a deal, so the last hand's result can be read. */
    private boolean waitedLongEnough(UUID key, Instant now) {
        Instant since = readySince.computeIfAbsent(key, k -> now);
        if (Duration.between(since, now).getSeconds() < dealDelaySeconds) {
            return false;
        }
        readySince.remove(key);
        return true;
    }

    // =====================================================================
    // Helpers
    // =====================================================================

    private Map<UUID, Game> loadGames(Tournament t) {
        Map<UUID, Game> games = new HashMap<>();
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

    private void notice(Tournament t, String type, Map<String, Object> data) {
        publish(new TournamentNotice(t.getId(), type, data));
    }

    private void publish(TournamentEvent event) {
        eventPublisher.publishEvent(event);
    }
}
