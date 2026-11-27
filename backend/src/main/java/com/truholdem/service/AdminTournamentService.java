package com.truholdem.service;

import com.truholdem.dto.AdminTournamentDto;
import com.truholdem.dto.CreateTournamentRequest;
import com.truholdem.dto.TournamentDetailResponse;
import com.truholdem.dto.TournamentSummaryResponse;
import com.truholdem.exception.ResourceNotFoundException;
import com.truholdem.model.Game;
import com.truholdem.model.Player;
import com.truholdem.model.RegistrationStatus;
import com.truholdem.model.TableStatus;
import com.truholdem.model.Tournament;
import com.truholdem.model.TournamentRegistration;
import com.truholdem.model.TournamentStatus;
import com.truholdem.model.TournamentTable;
import com.truholdem.model.User;
import com.truholdem.repository.TournamentEventRecordRepository;
import com.truholdem.repository.TournamentRepository;
import com.truholdem.repository.UserRepository;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * The tournament administration: everything an administrator can see and do.
 *
 * <p>Every change here is made under the tournament's lock, in one transaction with its audit
 * record (who, what, to what, why, before and after). Changes that touch chips or prizes are
 * never free edits: chips can only be moved from one player to another (so the total in play
 * is unchanged), a hand can only be voided back to the stacks it started with, a player can
 * be disqualified (their chips leave play and their prize is withheld) -- and prizes are only
 * ever worked out by the standings from the frozen field, never typed in.
 */
@Service
public class AdminTournamentService {

    private final TournamentRepository tournamentRepository;
    private final TournamentService tournamentService;
    private final TournamentDirectorService director;
    private final PokerGameService pokerGameService;
    private final UserRepository userRepository;
    private final TournamentEventRecordRepository eventRecords;
    private final AdminAuditService audit;
    private final TournamentEvents events;
    private final TournamentLocks locks;
    private final TransactionTemplate transaction;
    private final TransactionTemplate readOnly;

    public AdminTournamentService(TournamentRepository tournamentRepository,
                                  TournamentService tournamentService,
                                  TournamentDirectorService director,
                                  PokerGameService pokerGameService,
                                  UserRepository userRepository,
                                  TournamentEventRecordRepository eventRecords,
                                  AdminAuditService audit,
                                  TournamentEvents events,
                                  TournamentLocks locks,
                                  PlatformTransactionManager transactionManager) {
        this.tournamentRepository = tournamentRepository;
        this.tournamentService = tournamentService;
        this.director = director;
        this.pokerGameService = pokerGameService;
        this.userRepository = userRepository;
        this.eventRecords = eventRecords;
        this.audit = audit;
        this.events = events;
        this.locks = locks;
        this.transaction = new TransactionTemplate(transactionManager);
        this.readOnly = new TransactionTemplate(transactionManager);
        this.readOnly.setReadOnly(true);
        // One snapshot for the whole view. Read committed would let a table's pot and its
        // players' stacks come from either side of a hand being paid out, and the integrity
        // check would then count that pot twice (seen once in 544 samples on a live run).
        this.readOnly.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    // =====================================================================
    // Reading
    // =====================================================================

    public AdminTournamentDto.Overview overview() {
        return readOnly.execute(status -> {
            List<Tournament> all = tournamentRepository.findAll();
            List<TournamentSummaryResponse> scheduled = new ArrayList<>();
            List<TournamentSummaryResponse> inProgress = new ArrayList<>();
            List<TournamentSummaryResponse> completed = new ArrayList<>();
            List<TournamentSummaryResponse> cancelled = new ArrayList<>();
            all.stream()
                    .sorted((a, b) -> b.getCreatedAt().compareTo(a.getCreatedAt()))
                    .forEach(t -> {
                        TournamentSummaryResponse s = TournamentSummaryResponse.from(t);
                        switch (t.getStatus()) {
                            case REGISTERING -> scheduled.add(s);
                            case COMPLETED -> completed.add(s);
                            case CANCELLED -> cancelled.add(s);
                            default -> inProgress.add(s);
                        }
                    });
            return new AdminTournamentDto.Overview(TournamentService.countByStatus(all), scheduled, inProgress,
                    completed.stream().limit(50).toList(), cancelled.stream().limit(50).toList());
        });
    }

    public AdminTournamentDto.Detail detail(UUID tournamentId) {
        return readOnly.execute(status -> {
            Tournament t = find(tournamentId);
            Map<UUID, Game> games = director.loadGames(t);
            Map<UUID, Integer> tableNumberByPlayer = new HashMap<>();
            t.getActiveTables().forEach(table -> table.getPlayerIds()
                    .forEach(p -> tableNumberByPlayer.put(p, table.getTableNumber())));

            List<AdminTournamentDto.Entry> entries = t.getRegistrations().stream()
                    .sorted(TournamentRegistration.standingsOrder())
                    .map(r -> new AdminTournamentDto.Entry(r.getId(), r.getPlayerId(), r.getPlayerName(),
                            r.getEntryNumber(), r.getStatus(), r.getCurrentChips(), r.getPendingChips(),
                            r.isActive() ? tableNumberByPlayer.get(r.getPlayerId()) : null, r.getFinishPosition(),
                            r.getPrizeWon(), r.getPrizeWithheld(), r.getRebuysUsed(), r.getAddOnsUsed(),
                            r.getTimeBankSeconds(), r.getBustedAt(), r.getDisqualifiedReason(), r.getRegisteredAt()))
                    .toList();

            List<AdminTournamentDto.Waiting> waitlist = new ArrayList<>();
            for (int i = 0; i < t.getWaitlist().size(); i++) {
                var w = t.getWaitlist().get(i);
                waitlist.add(new AdminTournamentDto.Waiting(w.getId(), w.getPlayerId(), w.getPlayerName(), i + 1,
                        w.getJoinedAt()));
            }

            List<AdminTournamentDto.Table> tables = new ArrayList<>();
            for (TournamentTable table : t.getActiveTables()) {
                Game game = games.get(table.getId());
                if (game == null) {
                    continue;
                }
                Player toAct = game.getCurrentPlayer();
                List<AdminTournamentDto.Seat> seats = game.getPlayers().stream()
                        .sorted((a, b) -> Integer.compare(a.getSeatPosition(), b.getSeatPosition()))
                        .map(p -> new AdminTournamentDto.Seat(p.getUserId(), p.getName(), p.getSeatPosition(),
                                p.getChips(), p.getBetAmount(), p.isFolded(), p.isAllIn(), p.isSittingOut(),
                                toAct != null && toAct.getId().equals(p.getId())
                                        && game.getTableStatus() == TableStatus.RUNNING && !game.isFinished(),
                                p.getTimeBankSeconds(), p.getConsecutiveTimeouts()))
                        .toList();
                tables.add(new AdminTournamentDto.Table(table.getId(), game.getId(), table.getTableNumber(),
                        table.isFinalTable(), game.getTableStatus().name(), game.getHandNumber(),
                        game.getPhase() == null ? null : game.getPhase().name(), game.getCurrentPot(),
                        game.getButtonSeatPosition(), game.isDeadButton(), game.getSmallBlind(), game.getBigBlind(),
                        game.getAnte(), seats));
            }

            List<AdminTournamentDto.Event> recent = eventRecords
                    .findByTournamentIdOrderBySequenceDesc(tournamentId, PageRequest.of(0, 100)).stream()
                    .map(AdminTournamentDto.Event::from).toList();
            List<AdminTournamentDto.Audit> trail = audit.forTournament(tournamentId, 100).stream()
                    .map(AdminTournamentDto.Audit::from).toList();
            return new AdminTournamentDto.Detail(TournamentDetailResponse.from(t), entries, waitlist, tables,
                    integrity(t, games), recent, trail);
        });
    }

    public List<AdminTournamentDto.Event> eventsAfter(UUID tournamentId, long after) {
        return readOnly.execute(status -> eventRecords
                .findByTournamentIdAndSequenceGreaterThanOrderBySequenceAsc(tournamentId, after, PageRequest.of(0, 500))
                .stream().map(AdminTournamentDto.Event::from).toList());
    }

    public List<AdminTournamentDto.Audit> auditTrail(int limit) {
        return readOnly.execute(status -> audit.latest(limit).stream().map(AdminTournamentDto.Audit::from).toList());
    }

    /**
     * Whether the books balance: chips sold against chips found, prizes recorded against the
     * pool, and every finishing place given exactly once (a tie of k at place p covers p to p+k-1).
     */
    static AdminTournamentDto.Integrity integrity(Tournament t, Map<UUID, Game> games) {
        long expected = t.getExpectedChipsInPlay();
        long found = TournamentDirectorService.chipsAccountedFor(t, games);
        TreeMap<Integer, Integer> counts = new TreeMap<>();
        t.getRegistrations().stream().map(TournamentRegistration::getFinishPosition)
                .filter(java.util.Objects::nonNull)
                .forEach(p -> counts.merge(p, 1, Integer::sum));
        Map<Integer, Integer> covered = new HashMap<>();
        counts.forEach((place, count) -> {
            for (int p = place; p < place + count; p++) {
                covered.merge(p, 1, Integer::sum);
            }
        });
        List<Integer> duplicates = covered.entrySet().stream().filter(e -> e.getValue() > 1)
                .map(Map.Entry::getKey).sorted().toList();
        boolean complete = t.getStatus() == TournamentStatus.COMPLETED;
        int entries = t.getFinalEntries() != null ? t.getFinalEntries() : t.getEntryCount();
        List<Integer> missing = new ArrayList<>();
        if (complete) {
            for (int p = 1; p <= entries; p++) {
                if (!covered.containsKey(p)) {
                    missing.add(p);
                }
            }
        }
        long awarded = t.getPrizesAwarded();
        boolean chipsOk = complete || t.getStatus() == TournamentStatus.CANCELLED || expected == found;
        boolean prizesOk = complete ? awarded == t.getPrizePool() : awarded <= t.getPrizePool();
        boolean ok = chipsOk && prizesOk && duplicates.isEmpty() && missing.isEmpty();
        return new AdminTournamentDto.Integrity(expected, found, t.getPrizePool(), awarded, t.isFieldFinalized(),
                duplicates, missing, ok);
    }

    // =====================================================================
    // Lifecycle
    // =====================================================================

    public Tournament create(CreateTournamentRequest request, TournamentActor admin) {
        return transaction.execute(status -> {
            Tournament t = tournamentService.createTournament(request, admin);
            audit.record(admin, "TOURNAMENT_CREATED", "TOURNAMENT", t.getId(), t.getId(), null,
                    Map.of("settings", settingsOf(t)));
            return t;
        });
    }

    public void update(UUID tournamentId, CreateTournamentRequest request, String reason, TournamentActor admin) {
        locked(tournamentId, () -> {
            Map<String, Object> before = settingsOf(find(tournamentId));
            Tournament t = tournamentService.updateTournament(tournamentId, request, admin);
            audit.record(admin, "TOURNAMENT_EDITED", "TOURNAMENT", tournamentId, tournamentId, reason,
                    Map.of("before", before, "after", settingsOf(t)));
            return null;
        });
    }

    public void start(UUID tournamentId, TournamentActor admin) {
        locked(tournamentId, () -> {
            tournamentService.startTournament(tournamentId, admin);
            audit.record(admin, "TOURNAMENT_STARTED", "TOURNAMENT", tournamentId, tournamentId, null, Map.of());
            return null;
        });
    }

    public void pause(UUID tournamentId, String reason, TournamentActor admin) {
        locked(tournamentId, () -> {
            tournamentService.pauseTournament(tournamentId, admin);
            audit.record(admin, "TOURNAMENT_PAUSED", "TOURNAMENT", tournamentId, tournamentId, reason, Map.of());
            return null;
        });
    }

    public void resume(UUID tournamentId, String reason, TournamentActor admin) {
        locked(tournamentId, () -> {
            tournamentService.resumeTournament(tournamentId, admin);
            audit.record(admin, "TOURNAMENT_RESUMED", "TOURNAMENT", tournamentId, tournamentId, reason, Map.of());
            return null;
        });
    }

    public void cancel(UUID tournamentId, String reason, TournamentActor admin) {
        requireReason(reason);
        locked(tournamentId, () -> {
            TournamentStatus before = find(tournamentId).getStatus();
            tournamentService.cancelTournament(tournamentId, admin, reason);
            audit.record(admin, "TOURNAMENT_CANCELLED", "TOURNAMENT", tournamentId, tournamentId, reason,
                    Map.of("statusBefore", before.name()));
            return null;
        });
    }

    // =====================================================================
    // Registration, entries and the waiting list
    // =====================================================================

    /** Registers a player by username (before the start, or during late registration). */
    public void addPlayer(UUID tournamentId, String username, String reason, TournamentActor admin) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new ResourceNotFoundException("No account named " + username));
        locked(tournamentId, () -> {
            TournamentRegistration reg = tournamentService.registerPlayer(tournamentId, user.getId(), user.getUsername());
            audit.record(admin, "ENTRY_ADDED", "ENTRY", reg.getId(), tournamentId, reason,
                    Map.of("player", user.getUsername(), "entryNumber", reg.getEntryNumber()));
            return null;
        });
    }

    /** Removes an entrant before the start; the next player waiting takes the place. */
    public void removeEntry(UUID tournamentId, UUID entryId, String reason, TournamentActor admin) {
        requireReason(reason);
        locked(tournamentId, () -> {
            Tournament t = forUpdate(tournamentId);
            TournamentRegistration reg = t.findEntry(entryId)
                    .orElseThrow(() -> new ResourceNotFoundException("No such entry"));
            String name = reg.getPlayerName();
            if (!t.removeEntry(entryId)) {
                throw new IllegalStateException("The entry could not be removed");
            }
            List<TournamentRegistration> promoted = t.promoteFromWaitlist();
            tournamentRepository.save(t);
            audit.record(admin, "ENTRY_REMOVED", "ENTRY", entryId, tournamentId, reason, Map.of("player", name));
            events.notice(t, "PLAYER_UNREGISTERED", Map.of("playerId", reg.getPlayerId(),
                    "currentCount", t.getEntryCount()));
            events.notifyPlayer(t, name, "REMOVED_BY_ADMIN", Map.of("reason", reason));
            promoted.forEach(p -> events.notifyPlayer(t, p.getPlayerName(), "REGISTERED_FROM_WAITLIST", Map.of()));
            return null;
        });
    }

    public void promoteWaitlisted(UUID tournamentId, UUID waitlistId, String reason, TournamentActor admin) {
        locked(tournamentId, () -> {
            Tournament t = forUpdate(tournamentId);
            TournamentRegistration reg = t.promoteWaitlisted(waitlistId);
            tournamentRepository.save(t);
            audit.record(admin, "WAITLIST_PROMOTED", "WAITLIST", waitlistId, tournamentId, reason,
                    Map.of("player", reg.getPlayerName()));
            events.notifyPlayer(t, reg.getPlayerName(), "REGISTERED_FROM_WAITLIST", Map.of());
            events.notice(t, "PLAYER_REGISTERED_FROM_WAITLIST", Map.of("playerName", reg.getPlayerName()));
            return null;
        });
    }

    public void removeWaitlisted(UUID tournamentId, UUID waitlistId, String reason, TournamentActor admin) {
        locked(tournamentId, () -> {
            Tournament t = forUpdate(tournamentId);
            String name = t.getWaitlist().stream().filter(w -> waitlistId.equals(w.getId())).findFirst()
                    .map(w -> w.getPlayerName()).orElseThrow(() -> new ResourceNotFoundException("Not on the waiting list"));
            t.removeFromWaitlist(waitlistId);
            tournamentRepository.save(t);
            audit.record(admin, "WAITLIST_REMOVED", "WAITLIST", waitlistId, tournamentId, reason, Map.of("player", name));
            events.notice(t, "WAITLIST_LEFT", Map.of("playerName", name, "waiting", t.getWaitlist().size()));
            return null;
        });
    }

    // =====================================================================
    // Registration and rebuy periods
    // =====================================================================

    public void closeLateRegistration(UUID tournamentId, String reason, TournamentActor admin) {
        requireReason(reason);
        locked(tournamentId, () -> {
            Tournament t = forUpdate(tournamentId);
            if (!t.getStatus().isInProgress() || !t.isLateRegistrationOpen()) {
                throw new IllegalStateException("Late registration is not open");
            }
            t.closeLateRegistration();
            tournamentRepository.save(t);
            audit.record(admin, "LATE_REGISTRATION_CLOSED", "TOURNAMENT", tournamentId, tournamentId, reason,
                    Map.of("level", t.getCurrentLevel()));
            events.notice(t, "LATE_REGISTRATION_CLOSED", Map.of("level", t.getCurrentLevel(), "reason", "administrator"));
            return null;
        });
    }

    public void extendLateRegistration(UUID tournamentId, int throughLevel, String reason, TournamentActor admin) {
        requireReason(reason);
        locked(tournamentId, () -> {
            Tournament t = forUpdate(tournamentId);
            if (!t.getStatus().isInProgress()) {
                throw new IllegalStateException("Late registration is set before the start by editing the tournament");
            }
            int before = t.getLateRegistrationLevels();
            t.extendLateRegistration(throughLevel);
            tournamentRepository.save(t);
            audit.record(admin, "LATE_REGISTRATION_EXTENDED", "TOURNAMENT", tournamentId, tournamentId, reason,
                    Map.of("before", before, "after", throughLevel));
            events.notice(t, "LATE_REGISTRATION_EXTENDED", Map.of("throughLevel", throughLevel));
            return null;
        });
    }

    public void endRebuyPeriod(UUID tournamentId, String reason, TournamentActor admin) {
        requireReason(reason);
        locked(tournamentId, () -> {
            Tournament t = forUpdate(tournamentId);
            if (!t.isRebuyPeriodOpen()) {
                throw new IllegalStateException("The rebuy period is not open");
            }
            t.closeRebuyPeriod();
            tournamentRepository.save(t);
            audit.record(admin, "REBUY_PERIOD_ENDED", "TOURNAMENT", tournamentId, tournamentId, reason,
                    Map.of("level", t.getCurrentLevel()));
            events.notice(t, "REBUY_PERIOD_ENDED", Map.of("level", t.getCurrentLevel()));
            return null;
        });
    }

    // =====================================================================
    // Exceptional situations
    // =====================================================================

    /**
     * Disqualifies an entry: out now, every chip it held taken out of play, and the prize for
     * its place withheld. A seated player is removed between hands only.
     */
    public void disqualify(UUID tournamentId, UUID entryId, String reason, TournamentActor admin) {
        requireReason(reason);
        locked(tournamentId, () -> {
            Tournament t = forUpdate(tournamentId);
            if (!t.getStatus().isInProgress()) {
                throw new IllegalStateException("Only an entry in a running tournament can be disqualified");
            }
            TournamentRegistration reg = t.findEntry(entryId)
                    .orElseThrow(() -> new ResourceNotFoundException("No such entry"));
            if (!reg.isActive()) {
                throw new IllegalStateException("This entry is already out");
            }
            Map<UUID, Game> games = director.loadGames(t);
            Optional<TournamentTable> table = t.findTableOf(reg.getPlayerId());
            if (table.isPresent()) {
                Game game = games.get(table.get().getId());
                requireBetweenHands(game, table.get());
                int chips = pokerGameService.unseatTournamentPlayer(game.getId(), reg.getPlayerId());
                table.get().removePlayer(reg.getPlayerId());
                reg.updateChips(chips);
            }
            int chipsBefore = reg.getCurrentChips() + reg.getPendingChips();
            t.disqualify(reg, reason, Instant.now());
            tournamentRepository.save(t);
            audit.record(admin, "ENTRY_DISQUALIFIED", "ENTRY", entryId, tournamentId, reason,
                    Map.of("player", reg.getPlayerName(), "chipsRemovedFromPlay", chipsBefore));
            events.notice(t, "PLAYER_DISQUALIFIED", Map.of("playerId", reg.getPlayerId(),
                    "playerName", reg.getPlayerName(), "playersRemaining", t.getPlayersRemaining()));
            events.notifyPlayer(t, reg.getPlayerName(), "DISQUALIFIED", Map.of("reason", reason));
            return null;
        });
    }

    /**
     * Corrects a chip error by moving chips from one entry to another: the total in play is
     * unchanged, both tables must be between hands, and the giving entry keeps at least one chip.
     */
    public void transferChips(UUID tournamentId, UUID fromEntryId, UUID toEntryId, int amount, String reason,
                              TournamentActor admin) {
        requireReason(reason);
        if (amount <= 0) {
            throw new IllegalArgumentException("Move a positive number of chips");
        }
        if (fromEntryId.equals(toEntryId)) {
            throw new IllegalArgumentException("Choose two different entries");
        }
        locked(tournamentId, () -> {
            Tournament t = forUpdate(tournamentId);
            if (!t.getStatus().isInProgress()) {
                throw new IllegalStateException("Chips can only be corrected while the tournament is in play");
            }
            TournamentRegistration from = activeEntry(t, fromEntryId);
            TournamentRegistration to = activeEntry(t, toEntryId);
            Map<UUID, Game> games = director.loadGames(t);
            int fromBefore = stackOf(t, from, games);
            int toBefore = stackOf(t, to, games);
            if (fromBefore - amount < 1) {
                throw new IllegalArgumentException("The giving entry must keep at least one chip (disqualify instead)");
            }
            adjust(t, from, -amount, games);
            adjust(t, to, amount, games);
            tournamentRepository.save(t);
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("amount", amount);
            details.put("from", Map.of("player", from.getPlayerName(), "before", fromBefore, "after", fromBefore - amount));
            details.put("to", Map.of("player", to.getPlayerName(), "before", toBefore, "after", toBefore + amount));
            audit.record(admin, "CHIPS_CORRECTED", "ENTRY", fromEntryId, tournamentId, reason, details);
            events.notice(t, "CHIPS_CORRECTED", Map.of("from", from.getPlayerName(), "to", to.getPlayerName(),
                    "amount", amount));
            return null;
        });
    }

    /** Voids the hand in progress at a table: every player dealt in gets their starting stack back. */
    public void voidHand(UUID tournamentId, UUID tableId, String reason, TournamentActor admin) {
        requireReason(reason);
        locked(tournamentId, () -> {
            Tournament t = forUpdate(tournamentId);
            TournamentTable table = t.getActiveTables().stream().filter(tt -> tt.getId().equals(tableId)).findFirst()
                    .orElseThrow(() -> new ResourceNotFoundException("No such active table"));
            Map<UUID, Integer> restored = pokerGameService.voidTournamentHand(table.getGameId());
            audit.record(admin, "HAND_VOIDED", "TABLE", tableId, tournamentId, reason,
                    Map.of("tableNumber", table.getTableNumber(), "stacksRestored", restored));
            events.notice(t, "HAND_VOIDED", Map.of("tableNumber", table.getTableNumber()));
            return null;
        });
    }

    /** Runs one round of the director now -- after resolving an interruption, for instance. */
    public void runDirector(UUID tournamentId, String reason, TournamentActor admin) {
        director.processTournament(tournamentId);
        transaction.executeWithoutResult(status ->
                audit.record(admin, "DIRECTOR_RUN", "TOURNAMENT", tournamentId, tournamentId, reason, Map.of()));
    }

    // =====================================================================
    // Helpers
    // =====================================================================

    private TournamentRegistration activeEntry(Tournament t, UUID entryId) {
        TournamentRegistration reg = t.findEntry(entryId)
                .orElseThrow(() -> new ResourceNotFoundException("No such entry"));
        if (reg.getStatus() != RegistrationStatus.PLAYING) {
            throw new IllegalStateException(reg.getPlayerName() + " is not in play");
        }
        return reg;
    }

    private int stackOf(Tournament t, TournamentRegistration reg, Map<UUID, Game> games) {
        Optional<TournamentTable> table = t.findTableOf(reg.getPlayerId());
        if (table.isEmpty()) {
            return reg.getCurrentChips();
        }
        Game game = games.get(table.get().getId());
        requireBetweenHands(game, table.get());
        return game.getPlayers().stream().filter(p -> reg.getPlayerId().equals(p.getUserId()))
                .mapToInt(Player::getChips).findFirst().orElse(reg.getCurrentChips());
    }

    private void adjust(Tournament t, TournamentRegistration reg, int delta, Map<UUID, Game> games) {
        Optional<TournamentTable> table = t.findTableOf(reg.getPlayerId());
        if (table.isPresent()) {
            Game game = games.get(table.get().getId());
            pokerGameService.adjustTournamentChips(game.getId(), reg.getPlayerId(), delta);
            int now = game.getPlayers().stream().filter(p -> reg.getPlayerId().equals(p.getUserId()))
                    .mapToInt(Player::getChips).findFirst().orElse(reg.getCurrentChips() + delta);
            reg.updateChips(now);
        } else {
            reg.updateChips(reg.getCurrentChips() + delta);
        }
    }

    private static void requireBetweenHands(Game game, TournamentTable table) {
        if (game != null && game.getTableStatus() == TableStatus.RUNNING && !game.isFinished()) {
            throw new IllegalStateException("Table " + table.getTableNumber()
                    + " is in the middle of a hand: wait for it to finish (or void it)");
        }
    }

    private static void requireReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Give a reason: it is recorded in the audit log");
        }
    }

    private static Map<String, Object> settingsOf(Tournament t) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("name", t.getName());
        s.put("type", t.getTournamentType().name());
        s.put("buyIn", t.getBuyIn());
        s.put("startingChips", t.getStartingChips());
        s.put("players", t.getMinPlayers() + "-" + t.getMaxPlayers());
        s.put("seatsPerTable", t.getSeatsPerTable());
        s.put("levelMinutes", t.getBlindStructure().getLevelDurationMinutes());
        s.put("levels", t.getBlindStructure().getTotalLevels());
        s.put("scheduledStart", String.valueOf(t.getScheduledStartTime()));
        s.put("registrationOpens", String.valueOf(t.getRegistrationOpensAt()));
        s.put("lateRegistrationLevels", t.getLateRegistrationLevels());
        s.put("breaks", t.getBreakEveryLevels() + "x" + t.getBreakDurationMinutes());
        s.put("rebuy", t.getRebuyAmount() + "/" + t.getRebuyDeadlineLevel() + "/" + t.getMaxRebuys());
        s.put("addOn", t.getAddOnAmount() + "/" + t.getAddOnChips());
        s.put("maxReentries", t.getMaxReentries());
        s.put("payouts", t.isCustomPayout() ? t.getPayoutStructure() : "automatic");
        s.put("waitlist", t.isWaitlistEnabled());
        s.put("timeBankSeconds", t.getTimeBankSeconds());
        return s;
    }

    private <T> T locked(UUID tournamentId, java.util.function.Supplier<T> work) {
        return locks.withLock(tournamentId, () -> transaction.execute(status -> work.get()));
    }

    private Tournament forUpdate(UUID tournamentId) {
        return tournamentRepository.findByIdForUpdate(tournamentId)
                .orElseThrow(() -> new ResourceNotFoundException("Tournament not found: " + tournamentId));
    }

    private Tournament find(UUID tournamentId) {
        Tournament t = tournamentRepository.findById(tournamentId)
                .orElseThrow(() -> new ResourceNotFoundException("Tournament not found: " + tournamentId));
        t.getRegistrations().size();
        t.getWaitlist().size();
        Stream.of(t.getTables()).forEach(List::size);
        return t;
    }
}
