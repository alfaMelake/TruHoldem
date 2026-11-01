package com.truholdem.application.listener;

import com.truholdem.service.TablePresenceService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;
import org.springframework.web.socket.messaging.SessionSubscribeEvent;
import org.springframework.web.socket.messaging.SessionUnsubscribeEvent;

import java.security.Principal;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns WebSocket sessions into "who is sitting at which table".
 *
 * <p>A table page subscribes to its table's topic while it is open and the socket closes
 * when it is not, so these two events are the most honest answer available to "is that
 * seat still being played?" -- more honest than anything the page can be asked to say on a
 * timer, because a browser is free to stop running timers in a window that is not in front
 * and it does exactly that.
 *
 * <p>Distinct from the cluster listener alongside it, which exists to route messages
 * between server instances and is off unless clustering is enabled. This one is always on,
 * because a single server still has to know who is there.
 *
 * <p>Lives in the application layer rather than with the plain infrastructure listeners
 * because it calls into a service, which is what that layer is for -- turning something
 * that happened to the transport into something the game understands.
 */
@Component
public class TablePresenceListener {

    private static final Logger logger = LoggerFactory.getLogger(TablePresenceListener.class);

    /** The shared table feed every open table page subscribes to. */
    private static final Pattern GAME_TOPIC = Pattern.compile(
            "/topic/game/([0-9a-fA-F-]{36})");

    private final TablePresenceService presenceService;

    /**
     * Which table each table subscription is for, by session and subscription id. An
     * unsubscribe names only the subscription, so this is how closing one table's tab --
     * with others still open on the same socket -- is told apart from leaving them all.
     */
    private final Map<String, UUID> tableBySubscription = new ConcurrentHashMap<>();

    public TablePresenceListener(TablePresenceService presenceService) {
        this.presenceService = presenceService;
    }

    private static String subscriptionKey(String sessionId, String subscriptionId) {
        return sessionId + " " + subscriptionId;
    }

    @EventListener
    public void onSubscribe(SessionSubscribeEvent event) {
        StompHeaderAccessor headers = StompHeaderAccessor.wrap(event.getMessage());
        String sessionId = headers.getSessionId();
        String destination = headers.getDestination();
        Principal principal = headers.getUser();

        if (sessionId == null || destination == null || principal == null) {
            return;
        }

        Matcher matcher = GAME_TOPIC.matcher(destination);
        if (!matcher.matches()) {
            return;
        }

        try {
            UUID tableId = UUID.fromString(matcher.group(1));
            presenceService.watch(sessionId, tableId, principal.getName());
            String subscriptionId = headers.getSubscriptionId();
            if (subscriptionId != null) {
                tableBySubscription.put(subscriptionKey(sessionId, subscriptionId), tableId);
            }
            logger.debug("{} opened table {}", principal.getName(), tableId);
        } catch (IllegalArgumentException e) {
            logger.warn("Ignoring subscription to malformed table destination {}", destination);
        }
    }

    /** One table's tab closed: that table only, the session's others stay open. */
    @EventListener
    public void onUnsubscribe(SessionUnsubscribeEvent event) {
        StompHeaderAccessor headers = StompHeaderAccessor.wrap(event.getMessage());
        String sessionId = headers.getSessionId();
        String subscriptionId = headers.getSubscriptionId();
        if (sessionId == null || subscriptionId == null) {
            return;
        }

        UUID tableId = tableBySubscription.remove(subscriptionKey(sessionId, subscriptionId));
        if (tableId != null) {
            presenceService.stopWatching(sessionId, tableId);
        }
    }

    @EventListener
    public void onDisconnect(SessionDisconnectEvent event) {
        StompHeaderAccessor headers = StompHeaderAccessor.wrap(event.getMessage());
        String sessionId = headers.getSessionId();

        if (sessionId != null) {
            presenceService.stopWatching(sessionId);
            tableBySubscription.keySet().removeIf(key -> key.startsWith(sessionId + " "));
        }
    }
}
