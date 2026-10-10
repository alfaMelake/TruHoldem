package com.truholdem.service;

import com.truholdem.domain.event.*;
import com.truholdem.dto.CreateTournamentRequest;
import com.truholdem.exception.ResourceNotFoundException;
import com.truholdem.model.*;
import com.truholdem.repository.TournamentRegistrationRepository;
import com.truholdem.repository.TournamentRepository;
import com.truholdem.repository.TournamentTableRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;


/**
 * What players and tournament creators can do to a tournament.
 *
 * <p>Running the tournament once it has started -- dealing, settling hands, moving players
 * -- is the {@link TournamentDirectorService}'s job. Everything here that changes a tournament
 * does so under the tournament's lock, so it never races the director.
 *
 * <p>A player always acts as themselves: the account comes from the signed-in user, never
 * from the request, so nobody can register, rebuy or unregister on somebody else's behalf.
 * Starting, pausing, resuming and cancelling are for the tournament's creator.
 */
@Service
public class TournamentService {

    private static final Logger log = LoggerFactory.getLogger(TournamentService.class);

    private final TournamentRepository tournamentRepository;
    private final TournamentRegistrationRepository registrationRepository;
    private final TournamentTableRepository tableRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final TournamentDirectorService director;
    private final TournamentLocks locks;
    private final TransactionTemplate transaction;

    public TournamentService(TournamentRepository tournamentRepository,
                             TournamentRegistrationRepository registrationRepository,
                             TournamentTableRepository tableRepository,
                             ApplicationEventPublisher eventPublisher,
                             TournamentDirectorService director,
                             TournamentLocks locks,
                             PlatformTransactionManager transactionManager) {
        this.tournamentRepository = tournamentRepository;
        this.registrationRepository = registrationRepository;
        this.tableRepository = tableRepository;
        this.eventPublisher = eventPublisher;
        this.director = director;
        this.locks = locks;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    // =====================================================================
    // Creating
    // =====================================================================

    public Tournament createTournament(CreateTournamentRequest request, UUID creatorId, String creatorName) {
        log.info("Creating tournament: {} (type: {}) for {}", request.name(), request.type(), creatorName);
        validateCreateRequest(request);

        return transaction.execute(status -> {
            Tournament tournament = tournamentRepository.save(buildTournament(request, creatorId, creatorName));
            publishEvent(new TournamentCreated(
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

    // =====================================================================
    // Registration
    // =====================================================================

    /**
     * Registers the signed-in player. A Sit &amp; Go starts as soon as it is full; a late
     * registration is seated by the director within a second.
     */
    public TournamentRegistration registerPlayer(UUID tournamentId, UUID playerId, String playerName) {
        return locked(tournamentId, () -> {
            Tournament tournament = findTournamentOrThrow(tournamentId);
            if (tournament.isPlayerRegistered(playerId)) {
                throw new IllegalStateException("You are already registered for this tournament");
            }
            if (!tournament.canRegister()) {
                throw new IllegalStateException(tournament.getRegistrations().size() >= tournament.getMaxPlayers()
                        ? "Tournament is full"
                        : "Tournament is not accepting registrations");
            }

            // Persisted directly, so the registration in hand is the managed one: saving the
            // tournament would merge it and leave this instance a detached copy.
            TournamentRegistration registration = registrationRepository.save(
                    tournament.registerPlayer(playerId, playerName));

            publishEvent(new TournamentPlayerRegistered(
                tournamentId,
                playerId,
                playerName,
                tournament.getRegistrations().size(),
                tournament.getMaxPlayers()
            ));

            if (shouldAutoStart(tournament)) {
                log.info("Tournament {} is full, starting", tournamentId);
                director.start(tournament);
            }
            return registration;
        });
    }

    public void unregisterPlayer(UUID tournamentId, UUID playerId) {
        locks.run(tournamentId, () -> transaction.executeWithoutResult(status -> {
            Tournament tournament = findTournamentOrThrow(tournamentId);
            if (!tournament.unregisterPlayer(playerId)) {
                throw new IllegalStateException("You are not registered for this tournament");
            }
            tournamentRepository.save(tournament);
            publishEvent(new TournamentNotice(tournamentId, "PLAYER_UNREGISTERED", Map.of(
                    "playerId", playerId,
                    "currentCount", tournament.getRegistrations().size())));
        }));
    }

    // =====================================================================
    // Control -- the creator's
    // =====================================================================

    public void startTournament(UUID tournamentId, UUID requesterId) {
        locks.run(tournamentId, () -> transaction.executeWithoutResult(status -> {
            Tournament tournament = findTournamentOrThrow(tournamentId);
            requireCreator(tournament, requesterId);
            if (!tournament.canStart()) {
                throw new IllegalStateException(String.format(
                        "Tournament cannot start: %d of the %d players needed are registered",
                        tournament.getRegistrations().size(), tournament.getMinPlayers()));
            }
            director.start(tournament);
        }));
    }

    public void pauseTournament(UUID tournamentId, UUID requesterId) {
        locks.run(tournamentId, () -> transaction.executeWithoutResult(status -> {
            Tournament tournament = findTournamentOrThrow(tournamentId);
            requireCreator(tournament, requesterId);
            tournament.pause();
            tournamentRepository.save(tournament);
            publishEvent(new TournamentNotice(tournamentId, "TOURNAMENT_PAUSED", Map.of(
                    "level", tournament.getCurrentLevel())));
        }));
    }

    public void resumeTournament(UUID tournamentId, UUID requesterId) {
        locks.run(tournamentId, () -> transaction.executeWithoutResult(status -> {
            Tournament tournament = findTournamentOrThrow(tournamentId);
            requireCreator(tournament, requesterId);
            tournament.resume(tournament.getActiveTables().size());
            tournamentRepository.save(tournament);
            publishEvent(new TournamentNotice(tournamentId, "TOURNAMENT_RESUMED", Map.of(
                    "level", tournament.getCurrentLevel())));
        }));
    }

    public void cancelTournament(UUID tournamentId, UUID requesterId) {
        locks.run(tournamentId, () -> transaction.executeWithoutResult(status -> {
            Tournament tournament = findTournamentOrThrow(tournamentId);
            requireCreator(tournament, requesterId);
            director.cancel(tournament, "Cancelled by the organiser");
        }));
    }

    // =====================================================================
    // Rebuys and add-ons
    // =====================================================================

    public TournamentRegistration processRebuy(UUID tournamentId, UUID playerId) {
        return locked(tournamentId, () -> {
            Tournament tournament = findTournamentOrThrow(tournamentId);
            TournamentRegistration registration = tournament.findRegistration(playerId)
                .orElseThrow(() -> new ResourceNotFoundException("You are not in this tournament"));

            if (!registration.canRebuy()) {
                throw new IllegalStateException(
                        "Rebuy not available: rebuys are for a stack at or below the starting stack, "
                        + "during the rebuy period, up to the rebuy limit");
            }
            registration.rebuy(tournament.getStartingChips());
            tournamentRepository.save(tournament);

            publishEvent(new TournamentNotice(tournamentId, "PLAYER_REBOUGHT", Map.of(
                    "playerId", playerId,
                    "playerName", registration.getPlayerName(),
                    "rebuysUsed", registration.getRebuysUsed(),
                    "prizePool", tournament.getPrizePool())));
            log.info("{} rebought (#{}) in tournament {}", registration.getPlayerName(),
                    registration.getRebuysUsed(), tournamentId);
            return registration;
        });
    }

    public TournamentRegistration processAddOn(UUID tournamentId, UUID playerId) {
        return locked(tournamentId, () -> {
            Tournament tournament = findTournamentOrThrow(tournamentId);
            TournamentRegistration registration = tournament.findRegistration(playerId)
                .orElseThrow(() -> new ResourceNotFoundException("You are not in this tournament"));

            if (!registration.canAddOn()) {
                throw new IllegalStateException(
                        "Add-on not available: it is sold once, during the break at the end of the rebuy period");
            }
            registration.addOn(tournament.getAddOnChips());
            tournamentRepository.save(tournament);

            publishEvent(new TournamentNotice(tournamentId, "PLAYER_ADDED_ON", Map.of(
                    "playerId", playerId,
                    "playerName", registration.getPlayerName(),
                    "prizePool", tournament.getPrizePool())));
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
        tournament.getTables().forEach(t -> t.getPlayerIds().size());
        return tournament;
    }

    @Transactional(readOnly = true)
    public List<Tournament> getOpenTournaments() {
        return tournamentRepository.findOpenTournaments();
    }

    @Transactional(readOnly = true)
    public List<Tournament> getRunningTournaments() {
        return tournamentRepository.findRunningTournaments();
    }

    @Transactional(readOnly = true)
    public List<Tournament> getPlayerTournaments(UUID playerId) {
        return tournamentRepository.findByPlayerId(playerId);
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
            default -> tournamentRepository.findTop20ByOrderByCreatedAtDesc();
        };
    }

    // =====================================================================
    // Helpers
    // =====================================================================

    private <T> T locked(UUID tournamentId, Supplier<T> work) {
        return locks.withLock(tournamentId, () -> transaction.execute(status -> work.get()));
    }

    private Tournament findTournamentOrThrow(UUID tournamentId) {
        return tournamentRepository.findById(tournamentId)
            .orElseThrow(() -> new ResourceNotFoundException("Tournament not found: " + tournamentId));
    }

    private void requireCreator(Tournament tournament, UUID requesterId) {
        // A tournament nobody owns (created before tournaments had owners) is anybody's.
        if (tournament.getCreatedByUserId() != null && !tournament.isCreatedBy(requesterId)) {
            throw new AccessDeniedException("Only the tournament's organiser can do that");
        }
    }

    private void validateCreateRequest(CreateTournamentRequest request) {
        if (request.minPlayers() > request.maxPlayers()) {
            throw new IllegalArgumentException("Min players cannot exceed max players");
        }
        if (request.scheduledStartTime() != null && request.scheduledStartTime().isBefore(Instant.now())) {
            throw new IllegalArgumentException("The start time must be in the future");
        }
        if (request.type() == TournamentType.REBUY && (request.rebuyAmount() == null || request.rebuyAmount() <= 0)
                && request.buyIn() <= 0) {
            throw new IllegalArgumentException("A rebuy tournament needs a rebuy price");
        }
        if (request.type() == TournamentType.BOUNTY && request.bountyAmount() != null
                && request.bountyAmount() > request.buyIn()) {
            throw new IllegalArgumentException("The bounty cannot be more than the buy-in");
        }
        if (request.payoutStructure() != null && !request.payoutStructure().isEmpty()) {
            int total = request.payoutStructure().stream().mapToInt(Integer::intValue).sum();
            if (total != 100 || request.payoutStructure().stream().anyMatch(p -> p <= 0)) {
                throw new IllegalArgumentException("Payout percentages must be positive and add up to 100");
            }
        }
    }

    private boolean shouldAutoStart(Tournament tournament) {
        return tournament.getTournamentType() == TournamentType.SIT_AND_GO
            && tournament.getStatus() == TournamentStatus.REGISTERING
            && tournament.getRegistrations().size() >= tournament.getMaxPlayers();
    }

    private Tournament buildTournament(CreateTournamentRequest request, UUID creatorId, String creatorName) {
        Tournament.TournamentBuilder builder = Tournament.builder(request.name())
            .type(request.type())
            .startingChips(request.startingChips())
            .players(request.minPlayers(), request.maxPlayers())
            .buyIn(request.buyIn())
            .createdBy(creatorId, creatorName);

        BlindStructure structure = switch (request.blindStructureType() == null
                ? (request.type() == TournamentType.SIT_AND_GO ? "TURBO" : "STANDARD")
                : request.blindStructureType().toUpperCase()) {
            case "TURBO" -> BlindStructure.turbo();
            case "DEEP" -> BlindStructure.deep();
            default -> BlindStructure.standard();
        };
        if (request.levelDurationMinutes() != null && request.levelDurationMinutes() > 0) {
            structure = structure.withLevelDuration(request.levelDurationMinutes());
        }
        builder.blindStructure(structure);

        int seats = request.seatsPerTable() != null
                ? request.seatsPerTable()
                : Math.min(Tournament.DEFAULT_SEATS_PER_TABLE, Math.max(2, request.maxPlayers()));
        builder.seatsPerTable(seats);

        // A Sit & Go starts when it fills, so it has neither a start time nor late entries.
        if (request.type() != TournamentType.SIT_AND_GO) {
            builder.scheduledStart(request.scheduledStartTime());
            if (request.lateRegistrationLevels() != null) {
                builder.lateRegistration(request.lateRegistrationLevels());
            }
        }
        if (request.breakEveryLevels() != null && request.breakEveryLevels() > 0) {
            builder.breaks(request.breakEveryLevels(),
                    request.breakDurationMinutes() != null ? request.breakDurationMinutes() : 5);
        }

        if (request.type() == TournamentType.REBUY) {
            int rebuyPrice = request.rebuyAmount() != null && request.rebuyAmount() > 0
                    ? request.rebuyAmount() : request.buyIn();
            builder.rebuy(
                rebuyPrice,
                request.rebuyDeadlineLevel() != null ? request.rebuyDeadlineLevel() : 6,
                request.maxRebuys() != null ? request.maxRebuys() : 3
            );
            int addOnPrice = request.addOnAmount() != null ? request.addOnAmount() : 0;
            builder.addOn(addOnPrice, request.addOnChips() != null ? request.addOnChips() : request.startingChips());
        } else {
            // Only rebuy tournaments sell extra chips.
            builder.rebuy(0, 0, 0).addOn(0);
        }

        if (request.type() == TournamentType.BOUNTY) {
            builder.bounty(request.bountyAmount() != null && request.bountyAmount() > 0
                    ? request.bountyAmount() : request.buyIn() / 2);
        } else {
            builder.bounty(0);
        }

        if (request.payoutStructure() != null && !request.payoutStructure().isEmpty()) {
            builder.payoutStructure(request.payoutStructure());
        }

        return builder.build();
    }

    private void publishEvent(TournamentEvent event) {
        log.debug("Publishing tournament event: {}", event.getEventType());
        eventPublisher.publishEvent(event);
    }
}
