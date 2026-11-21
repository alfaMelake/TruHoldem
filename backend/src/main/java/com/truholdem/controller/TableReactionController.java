package com.truholdem.controller;

import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.truholdem.config.api.ApiV1Config;
import com.truholdem.dto.TableReactionDto;
import com.truholdem.service.GameAuthorizationService;
import com.truholdem.service.TableReactionService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * Emotes and throwables at a table. Each one is played on every screen watching the
 * table, from its {@code /topic/game/{tableId}/reactions} feed; nothing is stored.
 */
@RestController
@ApiV1Config
@RequestMapping("/poker/tables/{tableId}/reactions")
@Tag(name = "Table reactions", description = "Emotes and throwables between the players at a table")
public class TableReactionController {

    private final TableReactionService reactionService;
    private final GameAuthorizationService authorizationService;

    public TableReactionController(TableReactionService reactionService,
                                   GameAuthorizationService authorizationService) {
        this.reactionService = reactionService;
        this.authorizationService = authorizationService;
    }

    /**
     * {@code kind} is {@code EMOTE} or {@code THROW}; a throw names the seat it is aimed at.
     * {@code clientId} comes back on the broadcast so the sender can skip its own echo.
     */
    public record SendReactionRequest(String kind, String item, UUID targetPlayerId, String clientId) {
    }

    @PostMapping
    @Operation(summary = "Send an emote or throw something",
            description = "An emote plays on the sender's seat; a throwable flies from the sender's seat to the "
                    + "target's. Only players seated at the table can send them.")
    public ResponseEntity<TableReactionDto> send(@PathVariable UUID tableId, @RequestBody SendReactionRequest request) {
        UUID userId = authorizationService.getCurrentUserId()
                .orElseThrow(() -> new AccessDeniedException("You must be signed in"));
        return ResponseEntity.ok(reactionService.send(
                tableId, userId, request.kind(), request.item(), request.targetPlayerId(), request.clientId()));
    }
}
