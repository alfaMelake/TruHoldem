package com.truholdem.controller;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.truholdem.config.api.ApiV1Config;
import com.truholdem.dto.ChatMessageDto;
import com.truholdem.service.GameAuthorizationService;
import com.truholdem.service.TableChatService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * A table's chat room. Messages are sent here and stored; everyone seated at the table
 * receives each one on their {@code /user/queue/chat/{tableId}} WebSocket queue.
 *
 * <p>The sender is always the signed-in account, and the table is the one in the path:
 * nothing about who is talking, or where, is taken from the request body.
 */
@RestController
@ApiV1Config
@RequestMapping("/poker/tables/{tableId}/chat")
@Tag(name = "Table chat", description = "Chat between the players seated at a table")
public class TableChatController {

    private final TableChatService chatService;
    private final GameAuthorizationService authorizationService;

    public TableChatController(TableChatService chatService, GameAuthorizationService authorizationService) {
        this.chatService = chatService;
        this.authorizationService = authorizationService;
    }

    /** What to say, and the sender's own id for it, so a retried send is stored once. */
    public record SendChatRequest(String content, String clientId) {
    }

    @GetMapping
    @Operation(summary = "Read the table's chat",
            description = "The latest messages, oldest first; pass `before` to page back through older ones. "
                    + "Only players seated at the table can read it.")
    public ResponseEntity<List<ChatMessageDto>> history(
            @PathVariable UUID tableId,
            @RequestParam(required = false) Instant before,
            @RequestParam(defaultValue = "50") int limit) {
        return ResponseEntity.ok(chatService.history(tableId, currentUser(), before, limit));
    }

    @PostMapping
    @Operation(summary = "Send a chat message",
            description = "Up to 300 characters of plain text, from a player seated at the table. "
                    + "Delivered to every seated player in real time.")
    public ResponseEntity<ChatMessageDto> send(@PathVariable UUID tableId, @RequestBody SendChatRequest request) {
        return ResponseEntity.ok(chatService.post(tableId, currentUser(), request.content(), request.clientId()));
    }

    private UUID currentUser() {
        return authorizationService.getCurrentUserId()
                .orElseThrow(() -> new AccessDeniedException("You must be signed in to chat"));
    }
}
