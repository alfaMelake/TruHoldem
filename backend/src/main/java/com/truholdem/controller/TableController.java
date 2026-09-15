package com.truholdem.controller;

import com.truholdem.config.api.ApiV1Config;
import com.truholdem.dto.CreateTableRequest;
import com.truholdem.dto.JoinTableRequest;
import com.truholdem.dto.TableSummary;
import com.truholdem.model.Game;
import com.truholdem.service.GameAuthorizationService;
import com.truholdem.service.PokerGameService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Lobby operations: see which tables exist and sit down at one.
 *
 * <p>Distinct from {@link PokerGameController}, which drives a hand already in progress.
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

    public TableController(PokerGameService pokerGameService,
                           GameAuthorizationService authorizationService) {
        this.pokerGameService = pokerGameService;
        this.authorizationService = authorizationService;
    }

    @GetMapping
    @Operation(summary = "List tables", description = "Tables open for seating or currently running.")
    public ResponseEntity<List<TableSummary>> listTables() {
        List<TableSummary> tables = pokerGameService.listTables().stream()
                .map(TableSummary::from)
                .toList();
        return ResponseEntity.ok(tables);
    }

    @PostMapping
    @Operation(summary = "Create a table", description = "Creates an empty table. No cards are dealt until the first hand starts.")
    public ResponseEntity<TableSummary> createTable(@Valid @RequestBody CreateTableRequest request) {
        Game table = pokerGameService.createTable(
                request.getName(),
                request.getMaxSeats(),
                request.getSmallBlind(),
                request.getBigBlind());
        return ResponseEntity.status(HttpStatus.CREATED).body(TableSummary.from(table));
    }

    @GetMapping("/{tableId}")
    @Operation(summary = "Get a table", description = "Full game state for a single table.")
    public ResponseEntity<Game> getTable(@PathVariable UUID tableId) {
        return ResponseEntity.ok(pokerGameService.getGame(tableId)
                .orElseThrow(() -> new java.util.NoSuchElementException("Table not found: " + tableId)));
    }

    @PostMapping("/{tableId}/join")
    @Operation(summary = "Join a table", description = "Takes a free seat. Joining mid-hand seats you for the next hand.")
    public ResponseEntity<Game> joinTable(@PathVariable UUID tableId,
                                          @Valid @RequestBody JoinTableRequest request) {
        UUID userId = authorizationService.getCurrentUserId().orElse(null);
        Game table = pokerGameService.joinTable(
                tableId,
                request.getPlayerName(),
                request.getStartingChips(),
                request.isBot(),
                request.isBot() ? null : userId);
        logger.info("{} joined table {}", request.getPlayerName(), tableId);
        return ResponseEntity.ok(table);
    }

    @PostMapping("/{tableId}/leave/{playerId}")
    @Operation(summary = "Leave a table", description = "Gives up the seat and frees it for someone else.")
    public ResponseEntity<Game> leaveTable(@PathVariable UUID tableId, @PathVariable UUID playerId) {
        authorizationService.validatePlayerAction(tableId, playerId);
        return ResponseEntity.ok(pokerGameService.leaveTable(tableId, playerId));
    }

    @PostMapping("/{tableId}/start")
    @Operation(summary = "Start the first hand", description = "Deals in every seated player. Needs at least 2.")
    public ResponseEntity<Game> startHand(@PathVariable UUID tableId) {
        return ResponseEntity.ok(pokerGameService.startTableHand(tableId));
    }
}
