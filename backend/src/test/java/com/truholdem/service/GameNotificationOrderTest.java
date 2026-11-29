package com.truholdem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

import com.truholdem.dto.PotSettlementDto;
import com.truholdem.dto.ShowdownResult;
import com.truholdem.dto.WebSocketGameUpdateMessage;
import com.truholdem.model.Game;
import com.truholdem.model.GameUpdateType;
import com.truholdem.model.HandSettlement;
import com.truholdem.model.Player;

/**
 * The messages a change to a table sends go out after it commits, in the order a player has
 * to see them -- the action, the chips it gave back, the pots it settled, the showdown -- and
 * each describes the table as it was committed. A transaction that rolls back sends nothing.
 */
@DisplayName("Table messages: after the commit, in order")
class GameNotificationOrderTest {

    private SimpMessagingTemplate messaging;
    private GameNotificationService notifications;
    private Game game;
    private Player seat;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        messaging = mock(SimpMessagingTemplate.class);
        ObjectProvider<TableSequencer.SharedCounter> noCluster = mock(ObjectProvider.class);
        when(noCluster.getIfAvailable()).thenReturn(null);
        notifications = new GameNotificationService(messaging, new TableSequencer(noCluster));

        game = new Game();
        game.setId(UUID.randomUUID());
        seat = new Player("alice", 1000);
        seat.setUserId(UUID.randomUUID());
        game.getPlayers().add(seat);
        game.setHandNumber(3);
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private PotSettlementDto settlement() {
        return PotSettlementDto.of(new HandSettlement(game, HandSettlement.Outcome.SHOWDOWN, Instant.now()));
    }

    private static void commit() {
        TransactionSynchronizationUtils.triggerAfterCommit();
        TransactionSynchronizationUtils.triggerAfterCompletion(TransactionSynchronization.STATUS_COMMITTED);
        TransactionSynchronizationManager.clearSynchronization();
    }

    private List<WebSocketGameUpdateMessage> published() {
        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(messaging, atLeastOnce()).convertAndSend(eq("/topic/game/" + game.getId()), payload.capture());
        return payload.getAllValues().stream().map(WebSocketGameUpdateMessage.class::cast).toList();
    }

    @Test
    @DisplayName("the hand-ending action reaches the table before the refunds, the settlement and the showdown")
    void handEndingActionFirst() {
        // The order the service makes them in when a call ends the hand: the settlement it
        // triggers reports itself before the action that triggered it is announced.
        notifications.broadcastPotRefunds(game, List.of(new PotSettlementDto.RefundDto(seat.getId(), 10, "UNCALLED")));
        notifications.broadcastPotSettlement(game, settlement());
        notifications.broadcastShowdown(game, new ShowdownResult(List.of(), 40, "alice wins"));
        notifications.broadcastPlayerAction(game, seat, "CALL", 20);

        verify(messaging, never()).convertAndSend(anyString(), any(Object.class));
        commit();

        List<WebSocketGameUpdateMessage> sent = published();
        assertThat(sent).extracting(WebSocketGameUpdateMessage::type).containsExactly(
                GameUpdateType.PLAYER_ACTION, GameUpdateType.POT_REFUNDED,
                GameUpdateType.POT_SETTLED, GameUpdateType.SHOWDOWN);
        assertThat(sent).extracting(WebSocketGameUpdateMessage::sequenceNumber).containsExactly(1L, 2L, 3L, 4L);
        // Every one carries the table, so a client applies each as it comes.
        assertThat(sent).allSatisfy(m -> assertThat(m.game()).isNotNull());
        assertThat(sent.get(2).payload()).isInstanceOf(PotSettlementDto.class);
    }

    @Test
    @DisplayName("each message is built from the table as it was committed, not as it was when queued")
    void builtAtCommit() {
        game.setCurrentPot(40);
        notifications.broadcastPlayerAction(game, seat, "CALL", 20);
        // Later in the same transaction the hand is settled and the pot paid out.
        game.setCurrentPot(0);
        seat.setChips(1040);
        notifications.broadcastPotSettlement(game, settlement());
        commit();

        assertThat(published()).allSatisfy(m -> {
            assertThat(m.game().currentPot()).isZero();
            assertThat(m.game().players().get(0).chips()).isEqualTo(1040);
        });
    }

    @Test
    @DisplayName("a transaction that rolls back sends nothing: no settlement is reported that did not happen")
    void rollbackSendsNothing() {
        notifications.broadcastPlayerAction(game, seat, "CALL", 20);
        notifications.broadcastPotSettlement(game, settlement());
        notifications.broadcastShowdown(game, new ShowdownResult(List.of(), 40, "alice wins"));

        TransactionSynchronizationUtils.triggerAfterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
        TransactionSynchronizationManager.clearSynchronization();

        verify(messaging, never()).convertAndSend(anyString(), any(Object.class));
        verify(messaging, never()).convertAndSendToUser(anyString(), anyString(), any(Object.class));
    }

    @Test
    @DisplayName("each transaction sends its own messages once")
    void oncePerTransaction() {
        notifications.broadcastPotSettlement(game, settlement());
        commit();
        TransactionSynchronizationManager.initSynchronization();
        notifications.broadcastGameUpdate(game);
        commit();

        assertThat(published()).extracting(WebSocketGameUpdateMessage::type)
                .containsExactly(GameUpdateType.POT_SETTLED, GameUpdateType.GAME_STATE);
    }
}
