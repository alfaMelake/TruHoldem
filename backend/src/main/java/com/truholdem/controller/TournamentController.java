package com.truholdem.controller;

import com.truholdem.config.api.ApiV1Config;
import com.truholdem.dto.*;
import com.truholdem.model.*;
import com.truholdem.service.GameAuthorizationService;
import com.truholdem.service.TournamentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;


/**
 * Tournaments: create one, register for it, run it, and follow it.
 *
 * <p>Every call acts as the signed-in account. Registering, unregistering, rebuying and
 * taking the add-on are always for yourself; starting, pausing, resuming and cancelling
 * are for the tournament's organiser -- whoever created it.
 */
@RestController
@ApiV1Config
@RequestMapping("/tournaments")
@Tag(name = "Tournaments", description = "Tournament management - create, register, control MTTs")
@SecurityRequirement(name = "bearerAuth")
public class TournamentController {

    private static final Logger log = LoggerFactory.getLogger(TournamentController.class);

    private final TournamentService tournamentService;
    private final GameAuthorizationService authorizationService;

    public TournamentController(TournamentService tournamentService,
                                GameAuthorizationService authorizationService) {
        this.tournamentService = tournamentService;
        this.authorizationService = authorizationService;
    }

    // ------------------------------------------------------------------ creating --

    @PostMapping
    @Operation(summary = "Create a new tournament", description = "Creates a tournament organised by the signed-in user")
    @ApiResponses({
        @ApiResponse(responseCode = "201", description = "Tournament created successfully"),
        @ApiResponse(responseCode = "400", description = "Invalid tournament configuration")
    })
    public ResponseEntity<TournamentDetailResponse> createTournament(
            @Valid @RequestBody CreateTournamentRequest request) {
        UUID userId = currentUserId();
        String username = currentUsername();

        Tournament tournament = tournamentService.createTournament(request, userId, username);
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(TournamentDetailResponse.from(tournamentService.getTournament(tournament.getId())));
    }

    // ------------------------------------------------------------------- reading --

    @GetMapping
    @Operation(summary = "List tournaments", description = "Returns a list of tournaments, optionally filtered by status")
    public ResponseEntity<List<TournamentSummaryResponse>> listTournaments(
            @Parameter(description = "Filter by status: OPEN, RUNNING, PAUSED, COMPLETED, or ALL")
            @RequestParam(required = false, defaultValue = "all") String status) {
        List<TournamentSummaryResponse> response = tournamentService.getTournamentsByStatus(status).stream()
            .map(TournamentSummaryResponse::from)
            .toList();
        return ResponseEntity.ok(response);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get tournament details",
            description = "Rules, clock, prizes, tables and standings of one tournament")
    public ResponseEntity<TournamentDetailResponse> getTournament(@PathVariable UUID id) {
        return ResponseEntity.ok(TournamentDetailResponse.from(tournamentService.getTournament(id)));
    }

    @GetMapping("/{id}/me")
    @Operation(summary = "My place in a tournament",
            description = "Whether you are registered, which table to open, and whether you can rebuy or add on")
    public ResponseEntity<MyTournamentStatusDto> getMyStatus(@PathVariable UUID id) {
        UUID userId = authorizationService.getCurrentUserId().orElse(null);
        return ResponseEntity.ok(MyTournamentStatusDto.of(tournamentService.getTournament(id), userId));
    }

    // -------------------------------------------------------------- registration --

    @PostMapping("/{id}/register")
    @Operation(summary = "Register for tournament",
            description = "Registers the signed-in user. A full Sit & Go starts straight away; "
                    + "during late registration you are seated within a second.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Registration successful"),
        @ApiResponse(responseCode = "404", description = "Tournament not found"),
        @ApiResponse(responseCode = "409", description = "Already registered, full, or closed")
    })
    public ResponseEntity<TournamentDetailResponse> registerForTournament(@PathVariable UUID id) {
        UUID userId = currentUserId();
        String username = currentUsername();
        log.info("Registering {} for tournament {}", username, id);

        tournamentService.registerPlayer(id, userId, username);
        return ResponseEntity.ok(TournamentDetailResponse.from(tournamentService.getTournament(id)));
    }

    @DeleteMapping("/{id}/register")
    @Operation(summary = "Unregister from tournament", description = "Withdraws the signed-in user before the start")
    public ResponseEntity<Void> unregisterFromTournament(@PathVariable UUID id) {
        tournamentService.unregisterPlayer(id, currentUserId());
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{id}/register/{playerId}")
    @Operation(summary = "Unregister from tournament (by id)",
            description = "Kept for older clients; you can only unregister yourself")
    public ResponseEntity<Void> unregisterById(@PathVariable UUID id, @PathVariable UUID playerId) {
        UUID userId = currentUserId();
        if (!userId.equals(playerId)) {
            throw new AccessDeniedException("You can only unregister yourself");
        }
        tournamentService.unregisterPlayer(id, userId);
        return ResponseEntity.noContent().build();
    }

    // ------------------------------------------------------------------- control --

    @PostMapping("/{id}/start")
    @Operation(summary = "Start tournament", description = "Starts the tournament early (organiser only)")
    public ResponseEntity<TournamentDetailResponse> startTournament(@PathVariable UUID id) {
        tournamentService.startTournament(id, currentUserId());
        return ResponseEntity.ok(TournamentDetailResponse.from(tournamentService.getTournament(id)));
    }

    @PostMapping("/{id}/pause")
    @Operation(summary = "Pause tournament",
            description = "Stops the clock; hands in progress finish, no new ones are dealt (organiser only)")
    public ResponseEntity<TournamentDetailResponse> pauseTournament(@PathVariable UUID id) {
        tournamentService.pauseTournament(id, currentUserId());
        return ResponseEntity.ok(TournamentDetailResponse.from(tournamentService.getTournament(id)));
    }

    @PostMapping("/{id}/resume")
    @Operation(summary = "Resume tournament", description = "Restarts the clock where it stopped (organiser only)")
    public ResponseEntity<TournamentDetailResponse> resumeTournament(@PathVariable UUID id) {
        tournamentService.resumeTournament(id, currentUserId());
        return ResponseEntity.ok(TournamentDetailResponse.from(tournamentService.getTournament(id)));
    }

    @PostMapping("/{id}/cancel")
    @Operation(summary = "Cancel tournament", description = "Calls the tournament off (organiser only)")
    public ResponseEntity<TournamentDetailResponse> cancelTournament(@PathVariable UUID id) {
        tournamentService.cancelTournament(id, currentUserId());
        return ResponseEntity.ok(TournamentDetailResponse.from(tournamentService.getTournament(id)));
    }

    // -------------------------------------------------------------------- tables --

    @GetMapping("/{id}/tables")
    @Operation(summary = "Get tournament tables", description = "Returns all active tables in the tournament")
    public ResponseEntity<List<TournamentDetailResponse.TableSummaryDto>> getTournamentTables(@PathVariable UUID id) {
        List<TournamentDetailResponse.TableSummaryDto> response = tournamentService.getTournamentTables(id).stream()
            .map(TournamentDetailResponse.TableSummaryDto::from)
            .toList();
        return ResponseEntity.ok(response);
    }

    @GetMapping("/{id}/tables/{tableId}")
    @Operation(summary = "Get specific table", description = "Returns details of a specific table in the tournament")
    public ResponseEntity<TableDetailResponse> getTournamentTable(@PathVariable UUID id, @PathVariable UUID tableId) {
        return ResponseEntity.ok(TableDetailResponse.from(tournamentService.getTournamentTable(id, tableId)));
    }

    // --------------------------------------------------------------- standings --

    @GetMapping("/{id}/leaderboard")
    @Operation(summary = "Get tournament leaderboard",
            description = "Players still in by chip count, then everybody out by finishing place")
    public ResponseEntity<List<LeaderboardEntryDto>> getLeaderboard(@PathVariable UUID id) {
        List<TournamentRegistration> registrations = tournamentService.getLeaderboard(id);
        List<LeaderboardEntryDto> leaderboard = IntStream.range(0, registrations.size())
            .mapToObj(i -> LeaderboardEntryDto.from(registrations.get(i), i + 1))
            .toList();
        return ResponseEntity.ok(leaderboard);
    }

    @GetMapping("/{id}/blinds")
    @Operation(summary = "Get blind levels", description = "Returns current and next blind levels with time remaining")
    public ResponseEntity<BlindInfoResponse> getBlindInfo(@PathVariable UUID id) {
        return ResponseEntity.ok(BlindInfoResponse.from(tournamentService.getTournament(id)));
    }

    // --------------------------------------------------------- rebuys & add-ons --

    @PostMapping("/{id}/rebuy")
    @Operation(summary = "Rebuy",
            description = "Buys a starting stack during the rebuy period, with a stack at or below the "
                    + "starting stack. Chips go on the table before your next hand.")
    public ResponseEntity<RebuyResponse> requestRebuy(@PathVariable UUID id) {
        TournamentRegistration registration = tournamentService.processRebuy(id, currentUserId());
        return ResponseEntity.ok(RebuyResponse.from(registration));
    }

    @PostMapping("/{id}/addon")
    @Operation(summary = "Add-on",
            description = "Buys the add-on, sold once during the break at the end of the rebuy period")
    public ResponseEntity<RebuyResponse> requestAddOn(@PathVariable UUID id) {
        TournamentRegistration registration = tournamentService.processAddOn(id, currentUserId());
        return ResponseEntity.ok(RebuyResponse.from(registration));
    }

    // ------------------------------------------------------------------ helpers --

    private UUID currentUserId() {
        return authorizationService.getCurrentUserId()
                .orElseThrow(() -> new AccessDeniedException("You must be signed in"));
    }

    private String currentUsername() {
        return authorizationService.getCurrentUsername()
                .orElseThrow(() -> new AccessDeniedException("You must be signed in"));
    }


    public record TableDetailResponse(
        UUID id,
        UUID gameId,
        int tableNumber,
        List<UUID> playerIds,
        int playerCount,
        boolean isFinalTable,
        boolean isActive
    ) {
        public static TableDetailResponse from(TournamentTable table) {
            return new TableDetailResponse(
                table.getId(),
                table.getGameId(),
                table.getTableNumber(),
                List.copyOf(table.getPlayerIds()),
                table.getPlayerCount(),
                table.isFinalTable(),
                table.isActive()
            );
        }
    }


    public record BlindInfoResponse(
        int currentLevel,
        TournamentDetailResponse.BlindLevelInfo currentBlinds,
        TournamentDetailResponse.BlindLevelInfo nextBlinds,
        long secondsToNextLevel,
        int levelDurationMinutes
    ) {
        public static BlindInfoResponse from(Tournament tournament) {
            BlindLevel current = tournament.getCurrentBlindLevel();
            BlindLevel next = tournament.getBlindStructure().getLevelAt(tournament.getCurrentLevel() + 1);
            return new BlindInfoResponse(
                tournament.getCurrentLevel(),
                TournamentDetailResponse.BlindLevelInfo.from(current, tournament.getCurrentLevel()),
                TournamentDetailResponse.BlindLevelInfo.from(next, tournament.getCurrentLevel() + 1),
                tournament.getSecondsLeftInLevel(java.time.Instant.now()),
                tournament.getBlindStructure().getLevelDurationMinutes()
            );
        }
    }


    public record RebuyResponse(
        UUID playerId,
        String playerName,
        int newChipCount,
        int pendingChips,
        int rebuysUsed,
        int rebuysRemaining,
        boolean canRebuyAgain,
        int addOnsUsed
    ) {
        public static RebuyResponse from(TournamentRegistration reg) {
            int maxRebuys = reg.getTournament().getMaxRebuys();
            return new RebuyResponse(
                reg.getPlayerId(),
                reg.getPlayerName(),
                reg.getCurrentChips() + reg.getPendingChips(),
                reg.getPendingChips(),
                reg.getRebuysUsed(),
                Math.max(0, maxRebuys - reg.getRebuysUsed()),
                reg.canRebuy(),
                reg.getAddOnsUsed()
            );
        }
    }
}
