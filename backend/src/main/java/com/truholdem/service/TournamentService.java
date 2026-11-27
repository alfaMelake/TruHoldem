package com.truholdem.service;

import com.truholdem.domain.event.TournamentCreated;
import com.truholdem.domain.event.TournamentPlayerRegistered;
import com.truholdem.dto.CreateTournamentRequest;
import com.truholdem.exception.ResourceNotFoundException;
import com.truholdem.model.BlindLevel;
import com.truholdem.model.BlindStructure;
import com.truholdem.model.RegistrationStatus;
import com.truholdem.model.Tournament;
import com.truholdem.model.TournamentRegistration;
import com.truholdem.model.TournamentSettings;
import com.truholdem.model.TournamentStatus;
import com.truholdem.model.TournamentTable;
import com.truholdem.model.TournamentType;
import com.truholdem.model.TournamentWaitlistEntry;
import com.truholdem.repository.TournamentRegistrationRepository;
import com.truholdem.repository.TournamentRepository;
import com.truholdem.repository.TournamentTableRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * What players, organisers and administrators can do to a tournament.
 *
 * <p><b>Who may do what.</b>
 * <ul>
 *   <li>A <em>player</em> acts only for themselves -- register, unregister before the start,
 *       join or leave the waiting list, re-enter, rebuy, take the add-on. The account always
 *       comes from the signed-in user, never from the request.</li>
 *   <li>The <em>organiser</em> (whoever created the tournament) may edit its settings, start
 *       it, or cancel it -- but only before it starts. Once a tournament is running nobody
 *       but an administrator can change its course.</li>
 *   <li>An <em>administrator</em> may do all of that at any time, and pause, resume or cancel
 *       a running tournament. A tournament with no recorded organiser is an administrator's.</li>
 * </ul>
 *
 * <p>Running the tournament once it has started -- dealing, settling hands, moving players
 * -- is the {@link TournamentDirectorService}'s job. Everything here that changes a tournament
 * locks its row in the database first (and takes the in-process lock), so it never races the
 * director or another request, on this server or another.
 */
@Service
public class TournamentService {

    private static final Logger log = LoggerFactory.getLogger(TournamentService.class);

    private final TournamentRepository tournamentRepository;
    private final TournamentRegistrationRepository registrationRepository;
    private final TournamentTableRepository tableRepository;
    private final TournamentEvents events;
    private final TournamentDirectorService director;
    private final TournamentLocks locks;
    private final TransactionTemplate transaction;

    public TournamentService(TournamentRepository tournamentRepository,
                             TournamentRegistrationRepository registrationRepository,
                             TournamentTableRepository tableRepository,
                             TournamentEvents events,
                             TournamentDirectorService director,
                             TournamentLocks locks,
                             PlatformTransactionManager transactionManager) {
        this.tournamentRepository = tournamentRepository;
        this.registrationRepository = registrationRepository;
        this.tableRepository = tableRepository;
        this.events = events;
        this.director = director;
        this.locks = locks;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    // =====================================================================
    // Creating and editing
    // =====================================================================

    public Tournament createTournament(CreateTournamentRequest request, UUID creatorId, String creatorName) {
        return createTournament(request, TournamentActor.player(creatorId, creatorName));
    }

    public Tournament createTournament(CreateTournamentRequest request, TournamentActor actor) {
        log.info("Creating tournament: {} (type: {}) for {}", request.name(), request.type(), actor.username());
        TournamentSettings settings = toSettings(request);

        return transaction.execute(status -> {
            Tournament tournament = Tournament.builder(settings.name())
                    .type(settings.type())
                    .createdBy(actor.userId(), actor.username())
                    .build();
            tournament.applySettings(settings);
            tournament = tournamentRepository.save(tournament);
            events.publish(tournament, new TournamentCreated(
                tournament.getId(),
                tournament.getName(),
                tournament.getTournamentType(),
                tournament.getBuyIn(),
                tournament.getStartingChips(),
                tournament.getMaxPlayers()
            ));
            log.info("Tournament created: {} (id: {})", tournament.getName(), tournament.getId());
            return tournament;
        });
    }

    /** Replaces a tournament's settings before it starts: its organiser, or an administrator. */
    public Tournament updateTournament(UUID tournamentId, CreateTournamentRequest request, TournamentActor actor) {
        TournamentSettings settings = toSettings(request);
        return locked(tournamentId, () -> {
            Tournament tournament = findForUpdate(tournamentId);
            requireControl(tournament, actor);
            if (tournament.getStatus() != TournamentStatus.REGISTERING) {
                throw new IllegalStateException("Settings can only be changed before the tournament starts");
            }
            tournament.applySettings(settings);
            List<TournamentRegistration> promoted = tournament.promoteFromWaitlist();
            Tournament saved = tournamentRepository.save(tournament);
            events.notice(saved, "TOURNAMENT_UPDATED", Map.of("name", saved.getName()));
            promoted.forEach(reg -> events.notifyPlayer(saved, reg.getPlayerName(), "REGISTERED_FROM_WAITLIST", Map.of()));
            return saved;
        });
    }

    // =====================================================================
    // Registration, the waiting list, re-entry
    // =====================================================================

    /**
     * Registers the signed-in player. A Sit &amp; Go starts as soon as it is full; a late
     * registration is seated by the director within a second.
     */
    public TournamentRegistration registerPlayer(UUID tournamentId, UUID playerId, String playerName) {
        return locked(tournamentId, () -> {
            Tournament tournament = findForUpdate(tournamentId);
            if (tournament.isPlayerRegistered(playerId)) {
                boolean active = tournament.findRegistration(playerId).map(TournamentRegistration::isActive).orElse(false);
                throw new IllegalStateException(active
                        ? "You are already registered for this tournament"
                        : "You have already entered this tournament" + (tournament.getTournamentType() == TournamentType.REENTRY
                                ? ": re-enter instead" : ""));
            }
            tournament.registrationProblem(Instant.now()).ifPresent(problem -> {
                throw new IllegalStateException(problem);
            });

            // Persisted directly, so the registration in hand is the managed one: saving the
            // tournament would merge it and leave this instance a detached copy.
            TournamentRegistration registration = registrationRepository.save(
                    tournament.registerPlayer(playerId, playerName));
            announceEntry(tournament, registration);

            if (shouldAutoStart(tournament)) {
                log.info("Tournament {} is full, starting", tournamentId);
                director.start(tournament);
            }
            return registration;
        });
    }

    /** A new entry for a player who is out, in a re-entry tournament while late registration is open. */
    public TournamentRegistration reenter(UUID tournamentId, UUID playerId, String playerName) {
        return locked(tournamentId, () -> {
            Tournament tournament = findForUpdate(tournamentId);
            TournamentRegistration entry = registrationRepository.save(tournament.reenter(playerId, playerName));
            announceEntry(tournament, entry);
            events.notice(tournament, "PLAYER_REENTERED", Map.of(
                    "playerId", playerId, "playerName", playerName, "entryNumber", entry.getEntryNumber(),
                    "prizePool", tournament.getPrizePool()));
            log.info("{} re-entered tournament {} (entry {})", playerName, tournamentId, entry.getEntryNumber());
            return entry;
        });
    }

    private void announceEntry(Tournament tournament, TournamentRegistration registration) {
        events.publish(tournament, new TournamentPlayerRegistered(
                tournament.getId(),
                registration.getPlayerId(),
                registration.getPlayerName(),
                tournament.getEntryCount(),
                tournament.getMaxPlayers()
        ));
        events.notifyPlayer(tournament, registration.getPlayerName(), "REGISTERED", Map.of(
                "entryNumber", registration.getEntryNumber(),
                "startsAt", String.valueOf(tournament.getScheduledStartTime()),
                "lateEntry", tournament.getStatus().isInProgress()));
    }

    public void unregisterPlayer(UUID tournamentId, UUID playerId) {
        locked(tournamentId, () -> {
            Tournament tournament = findForUpdate(tournamentId);
            if (!tournament.unregisterPlayer(playerId)) {
                throw new IllegalStateException("You are not registered for this tournament");
            }
            List<TournamentRegistration> promoted = tournament.promoteFromWaitlist();
            Tournament saved = tournamentRepository.save(tournament);
            events.notice(saved, "PLAYER_UNREGISTERED", Map.of(
                    "playerId", playerId,
                    "currentCount", saved.getEntryCount()));
            for (TournamentRegistration reg : promoted) {
                announceEntry(saved, reg);
                events.notifyPlayer(saved, reg.getPlayerName(), "REGISTERED_FROM_WAITLIST", Map.of());
            }
            return null;
        });
    }

    public TournamentWaitlistEntry joinWaitlist(UUID tournamentId, UUID playerId, String playerName) {
        return locked(tournamentId, () -> {
            Tournament tournament = findForUpdate(tournamentId);
            TournamentWaitlistEntry entry = tournament.joinWaitlist(playerId, playerName);
            Tournament saved = tournamentRepository.save(tournament);
            events.notice(saved, "WAITLIST_JOINED", Map.of("playerId", playerId, "playerName", playerName,
                    "waiting", saved.getWaitlist().size()));
            return entry;
        });
    }

    public void leaveWaitlist(UUID tournamentId, UUID playerId) {
        locked(tournamentId, () -> {
            Tournament tournament = findForUpdate(tournamentId);
            if (!tournament.leaveWaitlist(playerId)) {
                throw new IllegalStateException("You are not on the waiting list");
            }
            Tournament saved = tournamentRepository.save(tournament);
            events.notice(saved, "WAITLIST_LEFT", Map.of("playerId", playerId, "waiting", saved.getWaitlist().size()));
            return null;
        });
    }

    // =====================================================================
    // Control
    // =====================================================================

    public void startTournament(UUID tournamentId, UUID requesterId) {
        startTournament(tournamentId, TournamentActor.player(requesterId, null));
    }

    public void startTournament(UUID tournamentId, TournamentActor actor) {
        locked(tournamentId, () -> {
            Tournament tournament = findForUpdate(tournamentId);
            requireControl(tournament, actor);
            if (!tournament.canStart()) {
                throw new IllegalStateException(String.format(
                        "Tournament cannot start: %d of the %d players needed are registered",
                        tournament.getRegistrations().size(), tournament.getMinPlayers()));
            }
            director.start(tournament);
            return null;
        });
    }

    public void pauseTournament(UUID tournamentId, TournamentActor actor) {
        locked(tournamentId, () -> {
            Tournament tournament = findForUpdate(tournamentId);
            requireAdmin(actor, "Only an administrator can pause a running tournament");
            tournament.pause();
            tournamentRepository.save(tournament);
            events.notice(tournament, "TOURNAMENT_PAUSED", Map.of("level", tournament.getCurrentLevel()));
            return null;
        });
    }

    public void resumeTournament(UUID tournamentId, TournamentActor actor) {
        locked(tournamentId, () -> {
            Tournament tournament = findForUpdate(tournamentId);
            requireAdmin(actor, "Only an administrator can resume a tournament");
            tournament.resume(tournament.getActiveTables().size());
            tournamentRepository.save(tournament);
            events.notice(tournament, "TOURNAMENT_RESUMED", Map.of("level", tournament.getCurrentLevel()));
            return null;
        });
    }

    public void cancelTournament(UUID tournamentId, TournamentActor actor, String reason) {
        locked(tournamentId, () -> {
            Tournament tournament = findForUpdate(tournamentId);
            requireControl(tournament, actor);
            director.cancel(tournament, reason == null || reason.isBlank() ? "Cancelled by the organiser" : reason);
            return null;
        });
    }

    // =====================================================================
    // Rebuys and add-ons
    // =====================================================================

    public TournamentRegistration processRebuy(UUID tournamentId, UUID playerId) {
        return locked(tournamentId, () -> {
            Tournament tournament = findForUpdate(tournamentId);
            TournamentRegistration registration = tournament.findRegistration(playerId)
                .orElseThrow(() -> new ResourceNotFoundException("You are not in this tournament"));

            if (!registration.canRebuy()) {
                throw new IllegalStateException(
                        "Rebuy not available: rebuys are for a stack at or below the starting stack, "
                        + "during the rebuy period, up to the rebuy limit");
            }
            registration.rebuy(tournament.getStartingChips());
            tournamentRepository.save(tournament);

            events.notice(tournament, "PLAYER_REBOUGHT", Map.of(
                    "playerId", playerId,
                    "playerName", registration.getPlayerName(),
                    "rebuysUsed", registration.getRebuysUsed(),
                    "prizePool", tournament.getPrizePool()));
            log.info("{} rebought (#{}) in tournament {}", registration.getPlayerName(),
                    registration.getRebuysUsed(), tournamentId);
            return registration;
        });
    }

    public TournamentRegistration processAddOn(UUID tournamentId, UUID playerId) {
        return locked(tournamentId, () -> {
            Tournament tournament = findForUpdate(tournamentId);
            TournamentRegistration registration = tournament.findRegistration(playerId)
                .orElseThrow(() -> new ResourceNotFoundException("You are not in this tournament"));

            if (!registration.canAddOn()) {
                throw new IllegalStateException(
                        "Add-on not available: it is sold once, during the break at the end of the rebuy period");
            }
            registration.addOn(tournament.getAddOnChips());
            tournamentRepository.save(tournament);

            events.notice(tournament, "PLAYER_ADDED_ON", Map.of(
                    "playerId", playerId,
                    "playerName", registration.getPlayerName(),
                    "prizePool", tournament.getPrizePool()));
            return registration;
        });
    }

    // =====================================================================
    // Queries
    // =====================================================================

    @Transactional(readOnly = true)
    public Tournament getTournament(UUID tournamentId) {
        Tournament tournament = findTournamentOrThrow(tournamentId);
        // Touch the lazy collections so the caller can read them after the transaction.
        tournament.getRegistrations().size();
        tournament.getWaitlist().size();
        tournament.getTables().forEach(t -> t.getPlayerIds().size());
        return tournament;
    }

    @Transactional(readOnly = true)
    public List<Tournament> getOpenTournaments() {
        return tournamentRepository.findOpenTournaments();
    }

    /** Standings: players still in by chips, then everybody out by where they finished. */
    @Transactional(readOnly = true)
    public List<TournamentRegistration> getLeaderboard(UUID tournamentId) {
        Tournament tournament = findTournamentOrThrow(tournamentId);
        List<TournamentRegistration> standings = new ArrayList<>(tournament.getRegistrations());
        standings.sort(TournamentRegistration.standingsOrder());
        return standings;
    }

    @Transactional(readOnly = true)
    public List<TournamentTable> getTournamentTables(UUID tournamentId) {
        findTournamentOrThrow(tournamentId);
        return tableRepository.findActiveTablesByTournament(tournamentId);
    }

    @Transactional(readOnly = true)
    public TournamentTable getTournamentTable(UUID tournamentId, UUID tableId) {
        findTournamentOrThrow(tournamentId);
        return tableRepository.findById(tableId)
            .filter(t -> t.getTournament().getId().equals(tournamentId))
            .orElseThrow(() -> new ResourceNotFoundException("Table not found: " + tableId));
    }

    @Transactional(readOnly = true)
    public List<Tournament> getTournamentsByStatus(String status) {
        if (status == null || status.equalsIgnoreCase("all")) {
            return tournamentRepository.findTop20ByOrderByCreatedAtDesc();
        }

        return switch (status.toUpperCase()) {
            case "OPEN", "REGISTERING" -> tournamentRepository.findOpenTournaments();
            case "RUNNING", "ACTIVE" -> tournamentRepository.findRunningTournaments();
            case "PAUSED" -> tournamentRepository.findPausedTournaments();
            case "COMPLETED" -> tournamentRepository.findRecentlyCompleted();
            case "CANCELLED" -> tournamentRepository.findCancelled();
            default -> tournamentRepository.findTop20ByOrderByCreatedAtDesc();
        };
    }

    /** One of a player's entries, with how it ended. */
    public record EntryResult(UUID tournamentId, String tournamentName, TournamentType type,
                              TournamentStatus tournamentStatus, int entryNumber, RegistrationStatus status,
                              Integer finishPosition, int prizeWon, int entries, int buyIn,
                              Instant startTime, Instant endTime) {
    }

    /** A player's tournament record: every entry, and the totals. */
    public record PlayerTournamentHistory(int tournamentsPlayed, int entries, int cashes, int wins,
                                          Integer bestFinish, Double averageFinish, long totalPrizes,
                                          long totalBuyIns, List<EntryResult> results) {
    }

    /** Everything a player has entered: results and totals. Separate from cash-game statistics. */
    @Transactional(readOnly = true)
    public PlayerTournamentHistory getPlayerHistory(UUID playerId) {
        List<TournamentRegistration> regs = registrationRepository.findByPlayerIdOrderByRegisteredAtDesc(playerId);
        List<EntryResult> results = new ArrayList<>();
        for (TournamentRegistration r : regs) {
            Tournament t = r.getTournament();
            int entries = t.getFinalEntries() != null ? t.getFinalEntries() : t.getEntryCount();
            results.add(new EntryResult(t.getId(), t.getName(), t.getTournamentType(), t.getStatus(),
                    r.getEntryNumber(), r.getStatus(), r.getFinishPosition(), r.getPrizeWon(), entries,
                    t.getBuyIn(), t.getStartTime(), t.getEndTime()));
        }
        List<EntryResult> finished = results.stream().filter(e -> e.finishPosition() != null).toList();
        int tournaments = (int) results.stream().map(EntryResult::tournamentId).distinct().count();
        int cashes = (int) finished.stream().filter(e -> e.prizeWon() > 0).count();
        int wins = (int) finished.stream().filter(e -> e.finishPosition() == 1).count();
        Integer best = finished.stream().map(EntryResult::finishPosition).min(Comparator.naturalOrder()).orElse(null);
        OptionalDouble average = finished.stream().mapToInt(EntryResult::finishPosition).average();
        long prizes = results.stream().mapToLong(EntryResult::prizeWon).sum();
        long buyIns = regs.stream().mapToLong(r -> (long) r.getTournament().getBuyIn()
                + (long) r.getRebuysUsed() * r.getTournament().getRebuyAmount()
                + (long) r.getAddOnsUsed() * r.getTournament().getAddOnAmount()).sum();
        return new PlayerTournamentHistory(tournaments, results.size(), cashes, wins, best,
                average.isPresent() ? Math.round(average.getAsDouble() * 10) / 10.0 : null, prizes, buyIns, results);
    }

    // =====================================================================
    // Permissions
    // =====================================================================

    /**
     * The organiser before the start, or an administrator at any time. A tournament with no
     * recorded organiser is an administrator's alone.
     */
    void requireControl(Tournament tournament, TournamentActor actor) {
        if (actor.admin()) {
            return;
        }
        if (tournament.getCreatedByUserId() == null || !tournament.isCreatedBy(actor.userId())) {
            throw new AccessDeniedException("Only the tournament's organiser or an administrator can do that");
        }
        if (tournament.getStatus() != TournamentStatus.REGISTERING) {
            throw new AccessDeniedException("Once a tournament has started only an administrator can change it");
        }
    }

    private static void requireAdmin(TournamentActor actor, String message) {
        if (!actor.admin()) {
            throw new AccessDeniedException(message);
        }
    }

    /** Whether this actor may control the tournament now (shown to the client). */
    public static boolean canControl(Tournament tournament, TournamentActor actor) {
        return actor != null && tournament.isControllableBy(actor.userId(), actor.admin());
    }

    // =====================================================================
    // Settings
    // =====================================================================

    /** Checks a request and turns it into settings, filling each format's defaults. */
    public TournamentSettings toSettings(CreateTournamentRequest r) {
        if (r.minPlayers() > r.maxPlayers()) {
            throw new IllegalArgumentException("Min players cannot exceed max players");
        }
        TournamentType type = r.type();
        boolean sitAndGo = type == TournamentType.SIT_AND_GO;
        Instant now = Instant.now();
        Instant scheduled = sitAndGo ? null : r.scheduledStartTime();
        if (scheduled != null && scheduled.isBefore(now)) {
            throw new IllegalArgumentException("The start time must be in the future");
        }
        if (r.registrationOpensAt() != null && scheduled != null && !r.registrationOpensAt().isBefore(scheduled)) {
            throw new IllegalArgumentException("Registration must open before the start time");
        }
        if (r.payoutStructure() != null && !r.payoutStructure().isEmpty()) {
            int total = r.payoutStructure().stream().mapToInt(Integer::intValue).sum();
            if (total != 100 || r.payoutStructure().stream().anyMatch(p -> p <= 0)) {
                throw new IllegalArgumentException("Payout percentages must be positive and add up to 100");
            }
            if (r.payoutStructure().size() > r.maxPlayers()) {
                throw new IllegalArgumentException("More places paid than players allowed");
            }
        }

        BlindStructure structure;
        if (r.blindLevels() != null && !r.blindLevels().isEmpty()) {
            List<BlindLevel> levels = new ArrayList<>();
            for (int i = 0; i < r.blindLevels().size(); i++) {
                CreateTournamentRequest.BlindLevelRequest level = r.blindLevels().get(i);
                levels.add(new BlindLevel(i + 1, level.smallBlind(), level.bigBlind(), level.ante()));
            }
            int minutes = r.levelDurationMinutes() != null ? r.levelDurationMinutes() : 15;
            structure = BlindStructure.custom(levels, minutes);
        } else {
            String preset = r.blindStructureType() == null
                    ? (sitAndGo ? "TURBO" : "STANDARD")
                    : r.blindStructureType().toUpperCase();
            structure = switch (preset) {
                case "TURBO" -> BlindStructure.turbo();
                case "DEEP" -> BlindStructure.deep();
                default -> BlindStructure.standard();
            };
            if (r.levelDurationMinutes() != null && r.levelDurationMinutes() > 0) {
                structure = structure.withLevelDuration(r.levelDurationMinutes());
            }
        }

        // Nine seats a table at most; a Sit & Go, one table, six.
        int maxSeats = Tournament.maxSeatsFor(type);
        int seats = r.seatsPerTable() != null
                ? r.seatsPerTable()
                : Math.min(sitAndGo ? maxSeats : Tournament.DEFAULT_SEATS_PER_TABLE, Math.max(2, r.maxPlayers()));
        if (seats > maxSeats) {
            throw new IllegalArgumentException(sitAndGo
                    ? "A Sit & Go table has at most " + maxSeats + " seats"
                    : "A tournament table has at most " + maxSeats + " seats");
        }
        if (sitAndGo && r.maxPlayers() > seats) {
            throw new IllegalArgumentException("A Sit & Go is one table: at most " + seats + " players");
        }
        int lateLevels = sitAndGo ? 0 : (r.lateRegistrationLevels() != null ? r.lateRegistrationLevels() : 0);

        int rebuyAmount = 0;
        int rebuyDeadline = 0;
        int maxRebuys = 0;
        int addOnAmount = 0;
        int addOnChips = 0;
        int maxReentries = 0;
        switch (type) {
            case REBUY -> {
                rebuyAmount = r.rebuyAmount() != null && r.rebuyAmount() > 0 ? r.rebuyAmount() : r.buyIn();
                if (rebuyAmount <= 0) {
                    throw new IllegalArgumentException("A rebuy tournament needs a rebuy price");
                }
                rebuyDeadline = r.rebuyDeadlineLevel() != null ? r.rebuyDeadlineLevel() : 6;
                maxRebuys = r.maxRebuys() != null ? r.maxRebuys() : 3;
                addOnAmount = r.addOnAmount() != null ? r.addOnAmount() : 0;
                addOnChips = r.addOnChips() != null && r.addOnChips() > 0 ? r.addOnChips() : r.startingChips();
            }
            case REENTRY -> {
                maxReentries = r.maxReentries() != null ? r.maxReentries() : 1;
                if (lateLevels <= 0) {
                    throw new IllegalArgumentException(
                            "A re-entry tournament needs late registration: re-entries are made while it is open");
                }
            }
            default -> {
            }
        }

        return new TournamentSettings(
                r.name().trim(),
                r.description() == null || r.description().isBlank() ? null : r.description().trim(),
                type,
                r.startingChips(),
                r.minPlayers(),
                r.maxPlayers(),
                seats,
                r.buyIn(),
                structure,
                scheduled,
                r.registrationOpensAt(),
                lateLevels,
                r.breakEveryLevels() != null ? r.breakEveryLevels() : 0,
                r.breakDurationMinutes() != null ? r.breakDurationMinutes() : 5,
                rebuyAmount,
                rebuyDeadline,
                maxRebuys,
                addOnAmount,
                addOnChips,
                maxReentries,
                r.payoutStructure() == null ? List.of() : List.copyOf(r.payoutStructure()),
                Boolean.TRUE.equals(r.waitlistEnabled()),
                r.timeBankSeconds() != null ? r.timeBankSeconds() : Tournament.DEFAULT_TIME_BANK_SECONDS);
    }

    // =====================================================================
    // Helpers
    // =====================================================================

    <T> T locked(UUID tournamentId, Supplier<T> work) {
        return locks.withLock(tournamentId, () -> transaction.execute(status -> work.get()));
    }

    /** The tournament with its database row locked for the rest of the transaction. */
    Tournament findForUpdate(UUID tournamentId) {
        return tournamentRepository.findByIdForUpdate(tournamentId)
            .orElseThrow(() -> new ResourceNotFoundException("Tournament not found: " + tournamentId));
    }

    private Tournament findTournamentOrThrow(UUID tournamentId) {
        return tournamentRepository.findById(tournamentId)
            .orElseThrow(() -> new ResourceNotFoundException("Tournament not found: " + tournamentId));
    }

    private boolean shouldAutoStart(Tournament tournament) {
        return tournament.getTournamentType() == TournamentType.SIT_AND_GO
            && tournament.getStatus() == TournamentStatus.REGISTERING
            && tournament.getRegistrations().size() >= tournament.getMaxPlayers();
    }

    /** Totals by status, for an overview. */
    public static Map<TournamentStatus, Long> countByStatus(List<Tournament> tournaments) {
        Map<TournamentStatus, Long> counts = new LinkedHashMap<>();
        for (TournamentStatus s : TournamentStatus.values()) {
            counts.put(s, tournaments.stream().filter(t -> t.getStatus() == s).count());
        }
        return counts;
    }
}
