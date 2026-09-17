package com.truholdem.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.config.SimpleBrokerRegistration;

import com.truholdem.security.WebSocketAuthInterceptor;
import com.truholdem.websocket.WebSocketPresenceInterceptor;

/**
 * That an idle WebSocket carries heartbeats.
 *
 * <p>Worth a test of its own because the failure is silent and the consequence is not.
 * The broker only heartbeats if it is given a task scheduler; without one it advertises
 * {@code heart-beat: 0,0}, and a client told the server will not heartbeat stops sending
 * its own. Nothing then travels over an idle connection in either direction, so a browser
 * that goes away without closing its socket -- a phone browser being closed, which is the
 * ordinary case -- leaves a connection the server believes in for as long as TCP allows.
 *
 * <p>A seat is held open for exactly as long as that lasts, so the table went on dealing
 * hand after hand to a player who had put their phone down. None of it looks like a bug
 * at the point of configuration, which is why it is pinned here.
 */
@DisplayName("WebSocket heartbeat")
class WebSocketHeartbeatTest {

    private WebSocketConfig config() {
        return new WebSocketConfig(
                new AppProperties(),
                mock(WebSocketAuthInterceptor.class),
                mock(WebSocketPresenceInterceptor.class));
    }

    @Test
    @DisplayName("is configured on the broker, with a scheduler to drive it")
    void isConfiguredOnTheBrokerWithASchedulerToDriveIt() {
        MessageBrokerRegistry registry = mock(MessageBrokerRegistry.class);
        SimpleBrokerRegistration broker = mock(SimpleBrokerRegistration.class);
        when(registry.enableSimpleBroker("/topic", "/queue")).thenReturn(broker);
        when(broker.setHeartbeatValue(any())).thenReturn(broker);

        config().configureMessageBroker(registry);

        ArgumentCaptor<long[]> heartbeat = ArgumentCaptor.forClass(long[].class);
        verify(broker).setHeartbeatValue(heartbeat.capture());

        // Both directions: the server says something on an idle socket, and expects to be
        // told something back. Either of them being zero turns the beat off that way.
        assertThat(heartbeat.getValue()).hasSize(2);
        assertThat(heartbeat.getValue()[0]).isPositive();
        assertThat(heartbeat.getValue()[1]).isPositive();

        // Without this the values above are quietly ignored.
        verify(broker).setTaskScheduler(any());
    }
}
