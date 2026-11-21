package com.truholdem.service;

import com.truholdem.model.GameUpdateType;
import com.truholdem.dto.GameViewDto;
import com.truholdem.dto.PlayerActionMessageDto;
import com.truholdem.dto.ShowdownResult;
import com.truholdem.dto.WebSocketGameUpdateMessage;
import com.truholdem.model.Game;
import com.truholdem.model.Player;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.UUID;

/**
 * Every WebSocket message a table sends out.
 *
 * <p>Each update goes to two kinds of destination, and the split is the whole reason
 * a player sees their own cards and nobody else's:
 *
 * <ul>
 *   <li>{@code /topic/game/{id}} — the shared feed. One set of bytes reaches every
 *       subscriber, so it carries {@link GameViewDto#forBroadcast}: board, pot, bets,
 *       whose turn it is, and face-down card counts. No hole cards at all.</li>
 *   <li>{@code /user/queue/game/{id}} — one private message per seated player, carrying
 *       {@link GameViewDto#forViewer} for that player's own account. This is where a
 *       player's two cards arrive.</li>
 * </ul>
 *
 * <p>Both go out together on every update. Sending the public message alone would leave
 * a client that just had a hand dealt with no way to learn its own cards short of
 * polling REST, which is what the private queue exists to avoid.
 */
@Service
public class GameNotificationService {

    private static final Logger logger = LoggerFactory.getLogger(GameNotificationService.class);

    private final SimpMessagingTemplate messagingTemplate;
    private final TableSequencer sequencer;

    public GameNotificationService(SimpMessagingTemplate messagingTemplate, TableSequencer sequencer) {
        this.messagingTemplate = messagingTemplate;
        this.sequencer = sequencer;
    }

    /**
     * Sends a message to the table's shared feed, numbered in its sequence so a client
     * can tell when one has gone missing.
     */
    private void publish(Game game, WebSocketGameUpdateMessage message) {
        TableSequencer.Stamp stamp = sequencer.next(game.getId());
        messagingTemplate.convertAndSend(
                (String) ("/topic/game/" + game.getId()),
                message.numbered(stamp.sequence(), stamp.epoch()));
    }

    /**
     * Sends every seated player the table as they alone are allowed to see it.
     *
     * <p>A seat's display name is its owner's account username, which is also the STOMP
     * principal, so it addresses the user destination directly.
     */
    private void sendPrivateViews(Game game, GameUpdateType type, String message) {
        for (Player seat : game.getPlayers()) {
            if (seat.getUserId() == null) {
                continue;
            }
            messagingTemplate.convertAndSendToUser(
                    seat.getName(),
                    "/queue/game/" + game.getId(),
                    new WebSocketGameUpdateMessage(
                            type,
                            GameViewDto.forViewer(game, seat.getUserId()),
                            null,
                            message));
        }
        logger.debug("Sent private views for game {} to {} seats", game.getId(), game.getPlayers().size());
    }

    public void broadcastGameUpdate(Game game) {
        if (game == null || game.getId() == null) return;

        String destination = "/topic/game/" + game.getId();

        WebSocketGameUpdateMessage message = new WebSocketGameUpdateMessage(
            GameUpdateType.GAME_STATE,
            GameViewDto.forBroadcast(game),
            null,
            "Game state updated"
        );


        publish(game, message);
        sendPrivateViews(game, GameUpdateType.PRIVATE_STATE, "Game state updated");
        logger.debug("Broadcast game update to {}", destination);
    }

    /**
     * Tells everyone still looking at a table that it no longer exists.
     *
     * <p>Sent before the row is deleted, while there is still a table to describe. A page
     * showing a deleted table would otherwise sit there polling for state the server can
     * no longer answer for, so this is what sends it back to the lobby.
     */
    public void broadcastTableClosed(Game game) {
        if (game == null || game.getId() == null) return;

        String destination = "/topic/game/" + game.getId();

        WebSocketGameUpdateMessage message = new WebSocketGameUpdateMessage(
            GameUpdateType.TABLE_CLOSED,
            GameViewDto.forBroadcast(game),
            null,
            "This table has been removed"
        );

        publish(game, message);
        sequencer.forget(game.getId());
        logger.debug("Broadcast table closed to {}", destination);
    }

    public void broadcastPlayerAction(Game game, Player player, String action, int amount) {
        if (game == null || game.getId() == null) return;

        String destination = "/topic/game/" + game.getId();

        PlayerActionMessageDto actionMessage = new PlayerActionMessageDto(
            player.getId(),
            player.getName(),
            action,
            amount,
            player.getChips(),
            player.getBetAmount()
        );

        WebSocketGameUpdateMessage message = new WebSocketGameUpdateMessage(
            GameUpdateType.PLAYER_ACTION,
            GameViewDto.forBroadcast(game),
            actionMessage,
            player.getName() + " performed " + action
        );

        publish(game, message);
        sendPrivateViews(game, GameUpdateType.PRIVATE_STATE, player.getName() + " performed " + action);
        logger.debug("Broadcast player action: {} {} {}", player.getName(), action, amount);
    }

    public void broadcastPhaseChange(Game game) {
        if (game == null || game.getId() == null) return;

        String destination = "/topic/game/" + game.getId();

        WebSocketGameUpdateMessage message = new WebSocketGameUpdateMessage(
            GameUpdateType.PHASE_CHANGE,
            GameViewDto.forBroadcast(game),
            null,
            "Phase changed to " + game.getPhase()
        );

        publish(game, message);
        sendPrivateViews(game, GameUpdateType.PRIVATE_STATE, "Phase changed to " + game.getPhase());
        logger.info("Broadcast phase change to {}: {}", destination, game.getPhase());
    }

    public void broadcastShowdown(Game game, ShowdownResult result) {
        if (game == null || game.getId() == null) return;

        String destination = "/topic/game/" + game.getId();

        WebSocketGameUpdateMessage message = new WebSocketGameUpdateMessage(
            GameUpdateType.SHOWDOWN,
            GameViewDto.forBroadcast(game),
            result,
            result.getMessage()
        );

        publish(game, message);
        sendPrivateViews(game, GameUpdateType.PRIVATE_STATE, result.getMessage());
        logger.info("Broadcast showdown result: {}", result.getMessage());
    }

    public void broadcastGameEnded(Game game, String winnerName) {
        if (game == null || game.getId() == null) return;

        String destination = "/topic/game/" + game.getId();

        WebSocketGameUpdateMessage message = new WebSocketGameUpdateMessage(
            GameUpdateType.GAME_ENDED,
            GameViewDto.forBroadcast(game),
            Map.of("winner", winnerName),
            "Game ended. Winner: " + winnerName
        );


        publish(game, message);
        sendPrivateViews(game, GameUpdateType.PRIVATE_STATE, "Game ended. Winner: " + winnerName);
        logger.info("Broadcast game ended: Winner {}", winnerName);
    }

    public void sendToUser(String username, String destination, Object payload) {
        messagingTemplate.convertAndSendToUser(username, destination, payload);
    }

    /**
     * An emote or a throwable, to everyone watching the table, spectators included. It goes
     * out on a topic of its own rather than the game feed: it is not part of the hand, and
     * the game feed is numbered, so an extra message there would read as one gone missing.
     */
    public void broadcastReaction(UUID tableId, Object reaction) {
        if (tableId == null) return;
        messagingTemplate.convertAndSend("/topic/game/" + tableId + "/reactions", reaction);
    }

    public void broadcastError(UUID gameId, String errorMessage) {
        if (gameId == null) return;

        String destination = "/topic/game/" + gameId + "/errors";

        Map<String, Object> errorDetails = Map.of(
            "type", "ERROR",
            "message", errorMessage,
            "timestamp", System.currentTimeMillis()
        );

        messagingTemplate.convertAndSend(destination, (Object) errorDetails);
    }

}
