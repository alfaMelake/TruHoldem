package com.truholdem.service;

import com.truholdem.model.GameUpdateType;
import com.truholdem.dto.GameViewDto;
import com.truholdem.dto.PlayerActionMessageDto;
import com.truholdem.dto.PotSettlementDto;
import com.truholdem.dto.ShowdownResult;
import com.truholdem.dto.WebSocketGameUpdateMessage;
import com.truholdem.model.Game;
import com.truholdem.model.Player;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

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
     * The order a transaction's messages go out in, whatever order the code made them in:
     * the action that changed the table first, then what it led to -- chips given back, the
     * pots settled, the showdown -- and the end of the game or the table last. A hand-ending
     * action used to reach every client after its own showdown, because the settlement it
     * triggered registered first.
     */
    static final int STAGE_ACTION = 0;
    static final int STAGE_STATE = 1;
    static final int STAGE_REFUNDS = 2;
    static final int STAGE_SETTLEMENT = 3;
    static final int STAGE_SHOWDOWN = 4;
    static final int STAGE_ENDED = 5;
    static final int STAGE_CLOSED = 6;

    private record Pending(int stage, int order, Runnable send) {
    }

    /**
     * One transaction's messages, held until it commits and then sent stage by stage, in the
     * order they were made within a stage. Never sent if it rolls back. Registered on the
     * transaction's own synchronizations, so a nested transaction has its own batch.
     */
    private final class OrderedSends implements TransactionSynchronization {
        private final List<Pending> pending = new ArrayList<>();

        @Override
        public void afterCommit() {
            List<Pending> batch = new ArrayList<>(pending);
            pending.clear();
            batch.sort(Comparator.comparingInt(Pending::stage).thenComparingInt(Pending::order));
            batch.forEach(p -> p.send().run());
        }

        private GameNotificationService owner() {
            return GameNotificationService.this;
        }
    }

    /**
     * Runs a send once the change it reports is committed, or at once outside a transaction.
     *
     * <p>Every change to a table is made in a transaction that can still fail when it commits
     * -- most often because another request changed the same table at the same moment. A
     * message sent before then can describe a state that never came to be: an action shown
     * to every player and then rolled back. Held until the commit, a message only ever
     * reports what actually happened, and one whose transaction rolls back is never sent.
     */
    private void afterCommit(int stage, Runnable send) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            send.run();
            return;
        }
        OrderedSends sends = TransactionSynchronizationManager.getSynchronizations().stream()
                .filter(sync -> sync instanceof OrderedSends ordered && ordered.owner() == this)
                .map(sync -> (OrderedSends) sync)
                .findFirst()
                .orElseGet(() -> {
                    OrderedSends fresh = new OrderedSends();
                    TransactionSynchronizationManager.registerSynchronization(fresh);
                    return fresh;
                });
        sends.pending.add(new Pending(stage, sends.pending.size(), send));
    }

    /**
     * Sends a message to the table's shared feed, numbered in its sequence so a client
     * can tell when one has gone missing. The number is taken as it is sent, so a message
     * that is never sent leaves no gap.
     *
     * <p>The message is built as it is sent, from the table as the transaction committed it:
     * every message of one change describes the same, final, table -- so a message that goes
     * out later never carries an older picture than one before it.
     */
    private void publish(Game game, int stage, Supplier<WebSocketGameUpdateMessage> message) {
        UUID tableId = game.getId();
        afterCommit(stage, () -> {
            TableSequencer.Stamp stamp = sequencer.next(tableId);
            messagingTemplate.convertAndSend(
                    (String) ("/topic/game/" + tableId),
                    message.get().numbered(stamp.sequence(), stamp.epoch()));
        });
    }

    /**
     * Sends every seated player the table as they alone are allowed to see it.
     *
     * <p>A seat's display name is its owner's account username, which is also the STOMP
     * principal, so it addresses the user destination directly. The views are built as they
     * are sent, from the table as the change committed it.
     */
    private void sendPrivateViews(Game game, int stage, GameUpdateType type, String message) {
        UUID tableId = game.getId();
        afterCommit(stage, () -> {
            int sent = 0;
            for (Player seat : game.getPlayers()) {
                if (seat.getUserId() == null) {
                    continue;
                }
                messagingTemplate.convertAndSendToUser(seat.getName(), "/queue/game/" + tableId,
                        new WebSocketGameUpdateMessage(type, GameViewDto.forViewer(game, seat.getUserId()), null, message));
                sent++;
            }
            logger.debug("Sent private views for game {} to {} seats", tableId, sent);
        });
    }

    public void broadcastGameUpdate(Game game) {
        if (game == null || game.getId() == null) return;

        String destination = "/topic/game/" + game.getId();

        publish(game, STAGE_STATE, () -> new WebSocketGameUpdateMessage(
            GameUpdateType.GAME_STATE,
            GameViewDto.forBroadcast(game),
            null,
            "Game state updated"
        ));
        sendPrivateViews(game, STAGE_STATE, GameUpdateType.PRIVATE_STATE, "Game state updated");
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

        publish(game, STAGE_CLOSED, () -> new WebSocketGameUpdateMessage(
            GameUpdateType.TABLE_CLOSED,
            GameViewDto.forBroadcast(game),
            null,
            "This table has been removed"
        ));
        UUID tableId = game.getId();
        afterCommit(STAGE_CLOSED, () -> sequencer.forget(tableId));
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

        publish(game, STAGE_ACTION, () -> new WebSocketGameUpdateMessage(
            GameUpdateType.PLAYER_ACTION,
            GameViewDto.forBroadcast(game),
            actionMessage,
            player.getName() + " performed " + action
        ));
        sendPrivateViews(game, STAGE_ACTION, GameUpdateType.PRIVATE_STATE, player.getName() + " performed " + action);
        logger.debug("Broadcast player action: {} {} {}", player.getName(), action, amount);
    }

    public void broadcastPhaseChange(Game game) {
        if (game == null || game.getId() == null) return;

        String destination = "/topic/game/" + game.getId();

        String phaseMessage = "Phase changed to " + game.getPhase();
        publish(game, STAGE_STATE, () -> new WebSocketGameUpdateMessage(
            GameUpdateType.PHASE_CHANGE,
            GameViewDto.forBroadcast(game),
            null,
            phaseMessage
        ));
        sendPrivateViews(game, STAGE_STATE, GameUpdateType.PRIVATE_STATE, phaseMessage);
        logger.info("Broadcast phase change to {}: {}", destination, game.getPhase());
    }

    public void broadcastShowdown(Game game, ShowdownResult result) {
        if (game == null || game.getId() == null) return;

        String destination = "/topic/game/" + game.getId();

        publish(game, STAGE_SHOWDOWN, () -> new WebSocketGameUpdateMessage(
            GameUpdateType.SHOWDOWN,
            GameViewDto.forBroadcast(game),
            result,
            result.getMessage()
        ));
        sendPrivateViews(game, STAGE_SHOWDOWN, GameUpdateType.PRIVATE_STATE, result.getMessage());
        logger.info("Broadcast showdown result: {}", result.getMessage());
    }

    /**
     * Chips going back before the board is run out: an uncalled bet, or chips nobody left in
     * the hand can win. Sent once, with the table as it then stands.
     */
    public void broadcastPotRefunds(Game game, List<PotSettlementDto.RefundDto> refunds) {
        if (game == null || game.getId() == null || refunds == null || refunds.isEmpty()) return;

        publish(game, STAGE_REFUNDS, () -> new WebSocketGameUpdateMessage(
            GameUpdateType.POT_REFUNDED,
            GameViewDto.forBroadcast(game),
            refunds,
            "Chips nobody could win were given back"
        ));
    }

    /**
     * How the hand's pots were settled -- every hand, contested or not, exactly once: it is
     * registered only by the settlement, which runs once per hand and only commits once.
     */
    public void broadcastPotSettlement(Game game, PotSettlementDto settlement) {
        if (game == null || game.getId() == null || settlement == null) return;

        publish(game, STAGE_SETTLEMENT, () -> new WebSocketGameUpdateMessage(
            GameUpdateType.POT_SETTLED,
            GameViewDto.forBroadcast(game),
            settlement,
            "Hand " + settlement.handNumber() + " settled"
        ));
    }

    /**
     * Running it once or twice: the choice offered, a player having answered, the outcome.
     * Each carries the table as it then stands -- for the players asked, their own seat's
     * answer in their own view -- so every client shows the same choice at the same moment.
     */
    public void broadcastRunIt(Game game, GameUpdateType type, Object payload, String message) {
        if (game == null || game.getId() == null) return;

        publish(game, STAGE_STATE, () -> new WebSocketGameUpdateMessage(
            type,
            GameViewDto.forBroadcast(game),
            payload,
            message
        ));
        sendPrivateViews(game, STAGE_STATE, GameUpdateType.PRIVATE_STATE, message);
    }

    public void broadcastGameEnded(Game game, String winnerName) {
        if (game == null || game.getId() == null) return;

        String destination = "/topic/game/" + game.getId();

        publish(game, STAGE_ENDED, () -> new WebSocketGameUpdateMessage(
            GameUpdateType.GAME_ENDED,
            GameViewDto.forBroadcast(game),
            Map.of("winner", winnerName),
            "Game ended. Winner: " + winnerName
        ));
        sendPrivateViews(game, STAGE_ENDED, GameUpdateType.PRIVATE_STATE, "Game ended. Winner: " + winnerName);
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
