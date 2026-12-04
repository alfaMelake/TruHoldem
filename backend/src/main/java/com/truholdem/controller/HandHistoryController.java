package com.truholdem.controller;

import com.truholdem.config.api.ApiV1Config;
import com.truholdem.dto.ErrorResponse;
import com.truholdem.dto.HandHistoryDto;
import com.truholdem.dto.HandSettlementDto;
import com.truholdem.dto.HandSummaryDto;
import com.truholdem.model.HandHistory;
import com.truholdem.model.HandViewer;
import com.truholdem.service.GameAuthorizationService;
import com.truholdem.service.HandHistoryService;
import com.truholdem.service.SettlementRecordService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;


/**
 * Hands that have been played. Whoever asks is shown their own cards and those the table
 * was shown, and nobody else's.
 */
@RestController
@ApiV1Config
@RequestMapping("/history")
@Tag(name = "Hand History", description = "Hand history retrieval, replay data, and history management")
@SecurityRequirement(name = "bearerAuth")
public class HandHistoryController {

    private final HandHistoryService handHistoryService;
    private final GameAuthorizationService authorizationService;
    private final SettlementRecordService settlementRecords;

    public HandHistoryController(HandHistoryService handHistoryService,
                                 GameAuthorizationService authorizationService,
                                 SettlementRecordService settlementRecords) {
        this.handHistoryService = handHistoryService;
        this.authorizationService = authorizationService;
        this.settlementRecords = settlementRecords;
    }

    @GetMapping("/mine")
    @Operation(
        summary = "Your own hands",
        description = "The hands you were dealt lately, newest first, and how each came out for you"
    )
    @ApiResponse(responseCode = "200", description = "Your hands retrieved successfully")
    public ResponseEntity<List<HandSummaryDto>> getOwnHands(
            @RequestParam(required = false, defaultValue = "cash") String scope,
            @RequestParam(required = false) UUID tournamentId) {
        return ResponseEntity.ok(handHistoryService.getOwnHands(viewer(), scope, tournamentId));
    }

    @GetMapping("/{historyId}")
    @Operation(
        summary = "Get a specific hand history",
        description = "Retrieve detailed history for a hand you were in, by its UUID"
    )
    @ApiResponses({
        @ApiResponse(
            responseCode = "200",
            description = "Hand history retrieved successfully",
            content = @Content(schema = @Schema(implementation = HandHistoryDto.class))
        ),
        @ApiResponse(
            responseCode = "404",
            description = "Hand history not found",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class))
        )
    })
    public ResponseEntity<HandHistoryDto> getHandHistory(
            @Parameter(description = "UUID of the hand history") @PathVariable UUID historyId) {
        return handHistoryService.viewHand(historyId, viewer())
            .map(ResponseEntity::ok)
            .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/game/{gameId}")
    @Operation(
        summary = "Get all hands for a game",
        description = "Retrieve all hand histories for a specific game"
    )
    @ApiResponse(responseCode = "200", description = "Hand histories retrieved successfully")
    public ResponseEntity<List<HandHistoryDto>> getGameHistory(
            @Parameter(description = "UUID of the game") @PathVariable UUID gameId) {
        return ResponseEntity.ok(handHistoryService.viewHands(handHistoryService.getGameHistory(gameId), viewer()));
    }

    @GetMapping("/game/{gameId}/paged")
    @Operation(
        summary = "Get hands for a game with pagination",
        description = "Retrieve paginated hand histories for a specific game"
    )
    @ApiResponse(responseCode = "200", description = "Paginated hand histories retrieved successfully")
    public ResponseEntity<Page<HandHistoryDto>> getGameHistoryPaged(
            @Parameter(description = "UUID of the game") @PathVariable UUID gameId,
            @Parameter(description = "Page number (0-based)", example = "0")
            @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "Page size", example = "20")
            @RequestParam(defaultValue = "20") int size) {
        HandViewer viewer = viewer();
        Page<HandHistory> history = handHistoryService.getGameHistory(gameId, page, size);
        return ResponseEntity.ok(history.map(hand -> HandHistoryDto.of(hand, viewer)));
    }

    @GetMapping("/player/{playerId}")
    @Operation(
        summary = "Get hands where a player participated",
        description = "Retrieve all hand histories where the specified player was involved"
    )
    @ApiResponse(responseCode = "200", description = "Hand histories retrieved successfully")
    public ResponseEntity<List<HandHistoryDto>> getPlayerHistory(
            @Parameter(description = "UUID of the player") @PathVariable UUID playerId) {
        return ResponseEntity.ok(handHistoryService.viewHands(handHistoryService.getPlayerHistory(playerId), viewer()));
    }

    @GetMapping("/wins/{playerName}")
    @Operation(
        summary = "Get hands where a player won",
        description = "Retrieve all hand histories where the specified player won the pot"
    )
    @ApiResponse(responseCode = "200", description = "Winning hand histories retrieved successfully")
    public ResponseEntity<List<HandHistoryDto>> getPlayerWins(
            @Parameter(description = "Player username") @PathVariable String playerName) {
        return ResponseEntity.ok(handHistoryService.viewHands(handHistoryService.getPlayerWins(playerName), viewer()));
    }

    @GetMapping("/recent")
    @Operation(
        summary = "Get recent hands",
        description = "Retrieve the most recently played hands across all games"
    )
    @ApiResponse(responseCode = "200", description = "Recent hand histories retrieved successfully")
    public ResponseEntity<List<HandHistoryDto>> getRecentHands() {
        return ResponseEntity.ok(handHistoryService.viewHands(handHistoryService.getRecentHands(), viewer()));
    }

    @GetMapping("/biggest-pots")
    @Operation(
        summary = "Get hands with biggest pots",
        description = "Retrieve hand histories ranked by pot size"
    )
    @ApiResponse(responseCode = "200", description = "Biggest pot hand histories retrieved successfully")
    public ResponseEntity<List<HandHistoryDto>> getBiggestPots() {
        return ResponseEntity.ok(handHistoryService.viewHands(handHistoryService.getBiggestPots(), viewer()));
    }

    @GetMapping("/{historyId}/replay")
    @Operation(
        summary = "Get replay data for a hand",
        description = """
            Generate replay data for a hand you were in.
            
            **Includes:**
            - Action-by-action sequence
            - Board state at each street
            - Pot sizes throughout the hand
            - Player stack changes
            """
    )
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Replay data generated successfully"),
        @ApiResponse(
            responseCode = "404",
            description = "Hand history not found",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class))
        )
    })
    public ResponseEntity<HandHistoryService.ReplayData> getReplayData(
            @Parameter(description = "UUID of the hand history") @PathVariable UUID historyId) {
        HandHistoryService.ReplayData replayData = handHistoryService.generateReplayData(historyId, viewer());
        if (replayData == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(replayData);
    }

    @GetMapping("/{historyId}/settlement")
    @Operation(
        summary = "How a hand you were in was settled",
        description = """
            The hand's permanent settlement record: every seat (what it put in, got back and won,
            and its answer to running the board twice), every chip given back and why, every pot
            with who could win it and each share paid from it run by run, and each run's board.
            Your own cards and those the table was shown; nobody else's.
            """
    )
    @ApiResponses({
        @ApiResponse(
            responseCode = "200",
            description = "Settlement retrieved",
            content = @Content(schema = @Schema(implementation = HandSettlementDto.class))
        ),
        @ApiResponse(
            responseCode = "404",
            description = "Not a hand you were in, or one played before settlements were recorded",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class))
        )
    })
    public ResponseEntity<HandSettlementDto> getSettlement(
            @Parameter(description = "UUID of the hand history") @PathVariable UUID historyId) {
        return settlementRecords.forHistory(historyId, viewer())
            .map(ResponseEntity::ok)
            .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/game/{gameId}/count")
    @Operation(
        summary = "Get hand count for a game",
        description = "Returns the total number of hands played in a game"
    )
    @ApiResponse(responseCode = "200", description = "Hand count retrieved successfully")
    public ResponseEntity<Long> getHandCount(
            @Parameter(description = "UUID of the game") @PathVariable UUID gameId) {
        long count = handHistoryService.getHandCount(gameId);
        return ResponseEntity.ok(count);
    }

    @DeleteMapping("/game/{gameId}")
    @Operation(
        summary = "Delete all history for a game",
        description = "Permanently delete all hand histories for a specific game. **This action cannot be undone.** **Requires ADMIN role.**"
    )
    @ApiResponses({
        @ApiResponse(responseCode = "204", description = "History deleted successfully"),
        @ApiResponse(
            responseCode = "404",
            description = "Game not found",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class))
        )
    })
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> deleteGameHistory(
            @Parameter(description = "UUID of the game") @PathVariable UUID gameId) {
        handHistoryService.deleteGameHistory(gameId);
        return ResponseEntity.noContent().build();
    }

    private HandViewer viewer() {
        return new HandViewer(
                authorizationService.getCurrentUserId()
                        .orElseThrow(() -> new AccessDeniedException("You must be signed in to see hands played")),
                authorizationService.getCurrentUsername().orElse(null));
    }
}
