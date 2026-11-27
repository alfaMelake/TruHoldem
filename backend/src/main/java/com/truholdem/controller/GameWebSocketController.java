package com.truholdem.controller;

import com.truholdem.dto.GameViewDto;
import com.truholdem.dto.PlayerActionRequest;
import com.truholdem.dto.WebSocketGameUpdateMessage;
import com.truholdem.model.Game;
import com.truholdem.model.GameUpdateType;
import com.truholdem.service.GameAuthorizationService;
import com.truholdem.service.PokerGameService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.annotation.SubscribeMapping;
import org.springframework.stereotype.Controller;

import java.security.Principal;
import java.util.UUID;

/**
 * The WebSocket entry point for a table.
 *
 * <p>Nothing here returns game state to a shared destination. An earlier version answered
 * both the action and the subscription by putting the {@code Game} entity on
 * {@code /topic/game/{id}}, which handed every subscriber the other players' hole cards
 * and the undealt deck along with it.
 *
 * <p>Instead, actions are applied and {@code PokerGameService} publishes the result
 * through {@link com.truholdem.service.GameNotificationService} -- a card-less payload to
 * the shared topic, and one private payload per seated player. A new subscriber is
 * answered directly with its own private view, so it starts with its own cards rather
 * than waiting for the next action to happen.
 */
@Controller
public class GameWebSocketController {

    private static final Logger logger = LoggerFactory.getLogger(GameWebSocketController.class);

    private final PokerGameService pokerGameService;
    private final GameAuthorizationService authorizationService;
    private final SimpMessagingTemplate messagingTemplate;

    public GameWebSocketController(PokerGameService pokerGameService,
                                   GameAuthorizationService authorizationService,
                                   SimpMessagingTemplate messagingTemplate) {
        this.pokerGameService = pokerGameService;
        this.authorizationService = authorizationService;
        this.messagingTemplate = messagingTemplate;
    }

    /**
     * Applies one player's action.
     *
     * <p>Deliberately returns nothing: the resulting state reaches everyone through the
     * service's own broadcast, which knows how to split public from private. Returning it
     * from here would publish a single payload to every subscriber.
     */
    @MessageMapping("/game/{gameId}/action")
    public void handlePlayerAction(
            @DestinationVariable UUID gameId,
            @Payload PlayerActionRequest actionRequest,
            Principal principal) {

        UUID playerId = UUID.fromString(actionRequest.getPlayerId());
        logger.info("WebSocket action for game {}: {} by {}", gameId, actionRequest.getAction(), name(principal));

        try {
            // The seat, not the socket, decides who may act. Without this any connected
            // client could push an action for a seat it does not own.
            authorizationService.validatePlayerAction(gameId, playerId);

            pokerGameService.playerAct(gameId, playerId, actionRequest.getAction(), actionRequest.getAmount(),
                    actionRequest.getActionId(), actionRequest.getExpectedSequence());

        } catch (Exception e) {
            logger.warn("Rejected action in game {} by {}: {}", gameId, name(principal), e.getMessage());
            sendErrorToUser(principal, gameId, e.getMessage());
        }
    }

    /**
     * Answers a fresh subscriber with the table as that one player is allowed to see it,
     * so a browser that just opened -- or just reconnected -- knows its own cards without
     * waiting for the next action.
     */
    @SubscribeMapping("/topic/game/{gameId}")
    public WebSocketGameUpdateMessage onGameSubscription(@DestinationVariable UUID gameId, Principal principal) {
        logger.info("{} subscribed to game {}", name(principal), gameId);

        Game game = pokerGameService.getGame(gameId).orElse(null);
        if (game == null) {
            return new WebSocketGameUpdateMessage(GameUpdateType.GAME_STATE, null, null, "Game not found");
        }

        // A SubscribeMapping reply goes only to the subscriber, so it may carry that
        // subscriber's own cards -- and only theirs.
        UUID viewerId = authorizationService.getCurrentUserId().orElse(null);
        return new WebSocketGameUpdateMessage(
                GameUpdateType.PRIVATE_STATE,
                GameViewDto.forViewer(game, viewerId),
                null,
                "Current game state");
    }

    private void sendErrorToUser(Principal principal, UUID gameId, String errorMessage) {
        if (principal == null) {
            return;
        }
        messagingTemplate.convertAndSendToUser(
                principal.getName(),
                "/queue/game/" + gameId,
                new WebSocketGameUpdateMessage(
                        GameUpdateType.GAME_STATE,
                        null,
                        null,
                        "Action rejected: " + errorMessage));
    }

    private static String name(Principal principal) {
        return principal == null ? "anonymous" : principal.getName();
    }
}
