package com.truholdem.controller;

import com.truholdem.domain.event.TournamentEvent;
import com.truholdem.domain.event.TournamentUserNotice;
import com.truholdem.dto.TournamentMessage;
import com.truholdem.service.TournamentEvents;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.Map;

/**
 * Sends tournament events to clients, after the change they describe has committed.
 *
 * <p>Every event of a tournament goes to {@code /topic/tournament/{id}} and is mirrored to
 * {@code /topic/tournaments/lobby}, carrying its sequence number within the tournament: a
 * client that has seen a higher number already holds a newer state, and ignores it. Notices
 * for one player (registered, started, moved, out, rebuy) go to that player's private queue,
 * {@code /user/queue/tournament}, wherever they are in the app.
 */
@Controller
public class TournamentWebSocketController {

    private static final Logger log = LoggerFactory.getLogger(TournamentWebSocketController.class);
    private static final String TOURNAMENT_TOPIC = "/topic/tournament/";
    private static final String LOBBY_TOPIC = "/topic/tournaments/lobby";
    private static final String USER_QUEUE = "/queue/tournament";

    private final SimpMessagingTemplate messagingTemplate;

    public TournamentWebSocketController(SimpMessagingTemplate messagingTemplate) {
        this.messagingTemplate = messagingTemplate;
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void handle(TournamentEvent event) {
        if (event instanceof TournamentUserNotice notice) {
            TournamentEvents.Message message = TournamentEvents.message(notice);
            messagingTemplate.convertAndSendToUser(notice.getUsername(), USER_QUEUE,
                    TournamentMessage.of(message.type(), notice.getTournamentId(), message.data(), 0));
            log.debug("Sent {} to {} for tournament {}", message.type(), notice.getUsername(), notice.getTournamentId());
            return;
        }
        TournamentEvents.Message message = TournamentEvents.message(event);
        broadcast(event, message.type(), message.data());
    }

    private void broadcast(TournamentEvent event, String type, Map<String, Object> data) {
        TournamentMessage message = TournamentMessage.of(type, event.getTournamentId(), data, event.getSequence());
        messagingTemplate.convertAndSend(TOURNAMENT_TOPIC + event.getTournamentId(), message);
        messagingTemplate.convertAndSend(LOBBY_TOPIC, message);
        log.debug("Broadcast {} #{} for tournament {}", type, event.getSequence(), event.getTournamentId());
    }
}
