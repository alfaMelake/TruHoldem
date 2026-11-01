package com.truholdem.application.listener;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.Principal;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;
import org.springframework.web.socket.messaging.SessionSubscribeEvent;
import org.springframework.web.socket.messaging.SessionUnsubscribeEvent;

import com.truholdem.service.TablePresenceService;

/**
 * Turning a socket's subscriptions into the tables a player has open -- several at once,
 * on the one socket, when they are multitabling.
 */
@DisplayName("Table presence listener")
class TablePresenceListenerTest {

    private TablePresenceService presence;
    private TablePresenceListener listener;

    private final Principal alice = () -> "alice";
    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        presence = new TablePresenceService();
        listener = new TablePresenceListener(presence);
    }

    private static Message<byte[]> frame(StompCommand command, String session, String subscription,
                                         String destination, Principal user) {
        StompHeaderAccessor headers = StompHeaderAccessor.create(command);
        headers.setSessionId(session);
        headers.setSubscriptionId(subscription);
        if (destination != null) {
            headers.setDestination(destination);
        }
        headers.setUser(user);
        headers.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders());
    }

    private void subscribe(String subscription, UUID table) {
        listener.onSubscribe(new SessionSubscribeEvent(this,
                frame(StompCommand.SUBSCRIBE, "s1", subscription, "/topic/game/" + table, alice), alice));
    }

    @Test
    @DisplayName("counts the player at every table they subscribe to on one socket")
    void countsEveryTable() {
        subscribe("sub-1", first);
        subscribe("sub-2", second);

        assertThat(presence.isWatching(first, "alice")).isTrue();
        assertThat(presence.isWatching(second, "alice")).isTrue();
    }

    @Test
    @DisplayName("unsubscribing one table stops counting that table only")
    void unsubscribingOneTable() {
        subscribe("sub-1", first);
        subscribe("sub-2", second);

        listener.onUnsubscribe(new SessionUnsubscribeEvent(this,
                frame(StompCommand.UNSUBSCRIBE, "s1", "sub-1", null, alice), alice));

        assertThat(presence.isWatching(first, "alice")).isFalse();
        assertThat(presence.isWatching(second, "alice")).isTrue();
    }

    @Test
    @DisplayName("ignores subscriptions that are not a table's feed")
    void ignoresOtherSubscriptions() {
        listener.onSubscribe(new SessionSubscribeEvent(this,
                frame(StompCommand.SUBSCRIBE, "s1", "sub-9", "/user/queue/chat/" + first, alice), alice));
        listener.onUnsubscribe(new SessionUnsubscribeEvent(this,
                frame(StompCommand.UNSUBSCRIBE, "s1", "sub-9", null, alice), alice));

        assertThat(presence.isWatching(first, "alice")).isFalse();
    }

    @Test
    @DisplayName("the socket closing stops counting all of its tables")
    void disconnectClearsAll() {
        subscribe("sub-1", first);
        subscribe("sub-2", second);

        listener.onDisconnect(new SessionDisconnectEvent(this,
                frame(StompCommand.DISCONNECT, "s1", null, null, alice), "s1", CloseStatus.NORMAL, alice));

        assertThat(presence.isWatching(first, "alice")).isFalse();
        assertThat(presence.isWatching(second, "alice")).isFalse();
    }
}
