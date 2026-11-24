package com.truholdem.controller;

import com.truholdem.config.api.ApiV1Config;
import com.truholdem.dto.CreateTableRequest;
import com.truholdem.dto.GameViewDto;
import com.truholdem.dto.JoinTableRequest;
import com.truholdem.dto.MyTableDto;
import com.truholdem.dto.TableSummaryDto;
import com.truholdem.model.Game;
import com.truholdem.service.GameAuthorizationService;
import com.truholdem.service.HandHistoryService;
import com.truholdem.service.PokerGameService;
import com.truholdem.service.TableSeatingService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Lobby operations: see which tables exist and sit down at one.
 *
 * <p>Distinct from {@link PokerGameController}, which drives a hand already in progress.
 *
 * <p>Every seat here belongs to a signed-in account, which is what lets the server decide
 * whose hole cards each connected client is allowed to see.
 */
@RestController
@ApiV1Config
@RequestMapping("/poker/tables")
@Tag(name = "Tables", description = "Lobby - list, create and join poker tables")
@Validated
public class TableController {

    private static final Logger logger = LoggerFactory.getLogger(TableController.class);

    private final PokerGameService pokerGameService;
    private final GameAuthorizationService authorizationService;
    private final TableSeatingService seatingService;
    private final HandHistoryService handHistoryService;

    public TableController(PokerGameService pokerGameService,
                           GameAuthorizationService authorizationService,
                           TableSeatingService seatingService,
                           HandHistoryService handHistoryService) {
        this.pokerGameService = pokerGameService;
        this.authorizationService = authorizationService;
        this.seatingService = seatingService;
        this.handHistoryService = handHistoryService;
    }

    @GetMapping
    @Operation(summary = "List tables", description = "Tables open for seating or currently running.")
    public ResponseEntity<List<TableSummaryDto>> listTables() {
        return ResponseEntity.ok(summaries(pokerGameService.listTables()));
    }

    @GetMapping("/mine")
    @Operation(summary = "Your tables",
            description = "The tables you hold a seat at, with your own seat and stack at each. Watching a "
                    + "table is not a seat, and nor is one you have left.")
    public ResponseEntity<List<MyTableDto>> myTables() {
        UUID userId = authorizationService.getCurrentUserId()
                .orElseThrow(() -> new AccessDeniedException("You must be signed in to see your tables"));
        List<MyTableDto> tables = pokerGameService.listTablesForUser(userId).stream()
                .map(table -> MyTableDto.from(table, userId))
                .toList();
        return ResponseEntity.ok(tables);
    }

    @GetMapping("/quick-join")
    @Operation(summary = "Find a table for Quick Join",
            description = "A lobby table with a free seat that you are not at, at the stakes of the table given "
                    + "(or the nearest), one with players before an empty one. No content when there is none. "
                    + "Nothing is reserved: the seat is taken by joining, after the buy-in is chosen.")
    public ResponseEntity<TableSummaryDto> quickJoin(@RequestParam(name = "near", required = false) UUID near) {
        UUID userId = authorizationService.getCurrentUserId()
                .orElseThrow(() -> new AccessDeniedException("You must be signed in to join a table"));
        return pokerGameService.findQuickJoinTable(userId, near)
                .map(table -> ResponseEntity.ok(summaries(List.of(table)).get(0)))
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PostMapping
    @Operation(summary = "Create a table", description = "Creates an empty table. No cards are dealt until the first hand starts.")
    public ResponseEntity<TableSummaryDto> createTable(@Valid @RequestBody CreateTableRequest request) {
        Game table = pokerGameService.createTable(
                request.getName(),
                request.getMaxSeats(),
                request.getSmallBlind(),
                request.getBigBlind());
        return ResponseEntity.status(HttpStatus.CREATED).body(summaries(List.of(table)).get(0));
    }

    /** Tables as the lobby shows them, their average pots looked up together. */
    private List<TableSummaryDto> summaries(List<Game> tables) {
        Map<UUID, Integer> averagePots = handHistoryService.getAveragePots(tables.stream().map(Game::getId).toList());
        return tables.stream()
                .map(table -> TableSummaryDto.from(table, averagePots.getOrDefault(table.getId(), 0)))
                .toList();
    }

    @GetMapping("/{tableId}")
    @Operation(summary = "Get a table", description = "Full game state for a single table.")
    public ResponseEntity<GameViewDto> getTable(@PathVariable UUID tableId) {
        Game table = pokerGameService.loadGame(tableId)
                .orElseThrow(() -> new java.util.NoSuchElementException("Table not found: " + tableId));
        return ResponseEntity.ok(viewFor(table));
    }

    @PostMapping("/{tableId}/join")
    @Operation(summary = "Join a table",
            description = "Buys in for 40 to 100 big blinds and takes the seat asked for (or the first free one) "
                    + "under your own account name. Joining mid-hand seats you for the next hand.")
    public ResponseEntity<GameViewDto> joinTable(@PathVariable UUID tableId,
                                          @Valid @RequestBody JoinTableRequest request) {
        UUID userId = authorizationService.getCurrentUserId()
                .orElseThrow(() -> new AccessDeniedException("You must be signed in to take a seat"));
        String username = authorizationService.getCurrentUsername()
                .orElseThrow(() -> new AccessDeniedException("You must be signed in to take a seat"));

        Game table = seatingService.takeSeat(
                tableId, username, request.getStartingChips(), userId, request.getSeatPosition());
        logger.info("{} joined table {}", username, tableId);
        return ResponseEntity.ok(viewFor(table));
    }

    @PostMapping("/{tableId}/leave/{playerId}")
    @Operation(summary = "Leave a table", description = "Gives up the seat and frees it for someone else.")
    public ResponseEntity<GameViewDto> leaveTable(@PathVariable UUID tableId, @PathVariable UUID playerId) {
        authorizationService.validatePlayerAction(tableId, playerId);
        return ResponseEntity.ok(viewFor(pokerGameService.leaveTable(tableId, playerId)));
    }

    /** How much to refill a busted seat to. */
    public record RefillRequest(int amount) {
    }

    /** How many chips to add to a stack. */
    public record TopUpRequest(int amount) {
    }

    /** True to sit out from the next hand, false to be dealt in again. */
    public record SitOutRequest(boolean away) {
    }

    /** Which hole cards to show: bit 0 the first card, bit 1 the second. */
    public record ShowCardsRequest(int cards) {
    }

    @PostMapping("/{tableId}/refill/{playerId}")
    @Operation(summary = "Refill a busted seat",
            description = "Buys an empty stack back in, between 20 and 100 big blinds. A busted seat that is "
                    + "not refilled within five minutes is given up.")
    public ResponseEntity<GameViewDto> refill(@PathVariable UUID tableId, @PathVariable UUID playerId,
                                              @RequestBody RefillRequest request) {
        authorizationService.validatePlayerAction(tableId, playerId);
        return ResponseEntity.ok(viewFor(pokerGameService.refill(tableId, playerId, request.amount())));
    }

    @PostMapping("/{tableId}/top-up/{playerId}")
    @Operation(summary = "Add chips to a stack",
            description = "Adds chips to a stack that is not empty, up to 100 big blinds in all. During a hand "
                    + "the player is in, the chips join the stack when the hand ends.")
    public ResponseEntity<GameViewDto> topUp(@PathVariable UUID tableId, @PathVariable UUID playerId,
                                             @RequestBody TopUpRequest request) {
        authorizationService.validatePlayerAction(tableId, playerId);
        return ResponseEntity.ok(viewFor(pokerGameService.topUp(tableId, playerId, request.amount())));
    }

    @PostMapping("/{tableId}/sit-out/{playerId}")
    @Operation(summary = "Sit out or come back",
            description = "Sitting out keeps the seat and its chips but deals the player out from the next hand. "
                    + "Once out of the hand the seat is in away mode, and is given up if the player has not "
                    + "come back within five minutes.")
    public ResponseEntity<GameViewDto> sitOut(@PathVariable UUID tableId, @PathVariable UUID playerId,
                                              @RequestBody SitOutRequest request) {
        authorizationService.validatePlayerAction(tableId, playerId);
        return ResponseEntity.ok(viewFor(pokerGameService.setSittingOut(tableId, playerId, request.away())));
    }

    @PostMapping("/{tableId}/show/{playerId}")
    @Operation(summary = "Show hole cards",
            description = "After the hand is over, shows one or both hole cards to the table.")
    public ResponseEntity<GameViewDto> showCards(@PathVariable UUID tableId, @PathVariable UUID playerId,
                                                 @RequestBody ShowCardsRequest request) {
        authorizationService.validatePlayerAction(tableId, playerId);
        return ResponseEntity.ok(viewFor(pokerGameService.showCards(tableId, playerId, request.cards())));
    }

    @DeleteMapping("/{tableId}")
    @Operation(summary = "Remove a table",
            description = "Deletes the table and its seats. Anyone signed in may do this for now; "
                    + "it is a way to clear abandoned tables out of the room, and will be narrowed "
                    + "to the table's owner later.")
    public ResponseEntity<Void> deleteTable(@PathVariable UUID tableId) {
        String username = authorizationService.getCurrentUsername()
                .orElseThrow(() -> new AccessDeniedException("You must be signed in to remove a table"));

        pokerGameService.deleteTable(tableId);
        logger.info("{} removed table {}", username, tableId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{tableId}/heartbeat")
    @Operation(summary = "Report that you are still at the table",
            description = "An open table page calls this every few seconds. A seat that stops calling it is "
                    + "freed, so a table never keeps dealing to somebody who has closed the tab.")
    public ResponseEntity<Void> heartbeat(@PathVariable UUID tableId) {
        UUID userId = authorizationService.getCurrentUserId()
                .orElseThrow(() -> new AccessDeniedException("You must be signed in to be at a table"));

        // Silently fine if the caller holds no seat: someone watching a table is welcome
        // to sit there, they just have no seat for the table to keep alive.
        pokerGameService.findSeatForUser(tableId, userId)
                .ifPresent(seat -> pokerGameService.markPresent(tableId, seat.getId()));

        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{tableId}/start")
    @Operation(summary = "Start the first hand",
            description = "Deals in every seated player. Needs at least 2, and you must be one of them.")
    public ResponseEntity<GameViewDto> startHand(@PathVariable UUID tableId) {
        authorizationService.validateNewHandAction(tableId);
        return ResponseEntity.ok(viewFor(pokerGameService.startTableHand(tableId)));
    }

    /**
     * Narrows a table to what the caller is allowed to see. Seats are bound to user ids
     * here, so the signed-in user gets their own hole cards and nobody else's.
     */
    private GameViewDto viewFor(Game table) {
        return GameViewDto.forViewer(table, authorizationService.getCurrentUserId().orElse(null));
    }
}
