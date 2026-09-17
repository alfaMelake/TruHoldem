package com.truholdem.websocket;

import com.truholdem.service.TablePresenceService;

import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.stereotype.Component;

/**
 * Notes that a WebSocket session is still alive, on every frame it sends.
 *
 * <p>Whether a session is open is not the same question as whether anybody is on the
 * other end of it. A browser that is closed, killed by the phone's OS, or carried out of
 * signal does not close its socket; the server goes on holding a connection nobody is
 * reading. Asking "is this session still registered?" answers yes for as long as that
 * lasts, which can be hours -- and the table, reading that as a player who is still
 * sitting there, deals hand after hand to an empty chair.
 *
 * <p>What makes the question answerable is that an idle session is not actually silent:
 * STOMP heartbeats arrive on this channel every few seconds. Stamping the time of every
 * frame, heartbeats included, turns "is the session open" into "when did we last hear
 * from it", which is the thing worth knowing.
 *
 * <p>Registered after the auth interceptor, so a frame only counts once it is known
 * whose session it came from.
 */
@Component
public class WebSocketPresenceInterceptor implements ChannelInterceptor {

    private final TablePresenceService presenceService;

    public WebSocketPresenceInterceptor(TablePresenceService presenceService) {
        this.presenceService = presenceService;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor headers = StompHeaderAccessor.wrap(message);
        String sessionId = headers.getSessionId();

        if (sessionId != null) {
            presenceService.heard(sessionId);
        }

        return message;
    }
}
