package com.truholdem.service;

import com.truholdem.dto.WebSocketGameUpdateMessage;
import com.truholdem.model.Game;
import com.truholdem.model.GameUpdateType;
import com.truholdem.model.Player;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The shared feed is numbered so a client can tell when it missed a broadcast; the
 * private views that go with each broadcast are not.
 */
class GameNotificationSequenceTest {

    private SimpMessagingTemplate messaging;
    private GameNotificationService notifications;
    private Game game;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        messaging = mock(SimpMessagingTemplate.class);
        ObjectProvider<TableSequencer.SharedCounter> noCluster = mock(ObjectProvider.class);
        when(noCluster.getIfAvailable()).thenReturn(null);
        notifications = new GameNotificationService(messaging, new TableSequencer(noCluster));

        game = new Game();
        game.setId(UUID.randomUUID());
        Player seat = new Player("alice", 1000);
        seat.setUserId(UUID.randomUUID());
        game.getPlayers().add(seat);
    }

    @Test
    @DisplayName("numbers each broadcast on the table's topic, one up each time")
    void numbersBroadcasts() {
        notifications.broadcastGameUpdate(game);
        notifications.broadcastPhaseChange(game);
        notifications.broadcastPlayerAction(game, game.getPlayers().get(0), "CHECK", 0);

        List<WebSocketGameUpdateMessage> sent = published();
        assertThat(sent).extracting(WebSocketGameUpdateMessage::sequenceNumber).containsExactly(1L, 2L, 3L);
        assertThat(sent).extracting(WebSocketGameUpdateMessage::sequenceEpoch).doesNotContainNull().containsOnly(sent.get(0).sequenceEpoch());
        assertThat(sent).extracting(WebSocketGameUpdateMessage::type)
                .containsExactly(GameUpdateType.GAME_STATE, GameUpdateType.PHASE_CHANGE, GameUpdateType.PLAYER_ACTION);
    }

    @Test
    @DisplayName("leaves the private views unnumbered")
    void privateViewsUnnumbered() {
        notifications.broadcastGameUpdate(game);

        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(messaging, atLeastOnce()).convertAndSendToUser(eq("alice"), anyString(), payload.capture());
        WebSocketGameUpdateMessage own = (WebSocketGameUpdateMessage) payload.getValue();
        assertThat(own.sequenceNumber()).isNull();
        assertThat(own.sequenceEpoch()).isNull();
    }

    @Test
    @DisplayName("starts a closed table's count afresh")
    void closedTableForgotten() {
        notifications.broadcastGameUpdate(game);
        notifications.broadcastTableClosed(game);
        notifications.broadcastGameUpdate(game);

        assertThat(published()).extracting(WebSocketGameUpdateMessage::sequenceNumber).containsExactly(1L, 2L, 1L);
    }

    private List<WebSocketGameUpdateMessage> published() {
        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(messaging, atLeastOnce()).convertAndSend(eq("/topic/game/" + game.getId()), payload.capture());
        return payload.getAllValues().stream().map(WebSocketGameUpdateMessage.class::cast).toList();
    }
}
