package com.truholdem.service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.truholdem.dto.ChatMessageDto;
import com.truholdem.exception.ChatRateLimitedException;
import com.truholdem.model.Game;
import com.truholdem.model.Player;
import com.truholdem.model.TableChatMessage;
import com.truholdem.repository.TableChatMessageRepository;

/**
 * Table chat: one room per table, open to the players seated at it.
 *
 * <p>Who may talk, and who hears it, is decided here from the seat list, never from
 * anything the client says. A message is accepted only from an account holding a seat at
 * that table, and is delivered only to the accounts holding seats there -- each on its own
 * user queue, the way private game views are -- so a room is isolated by construction: a
 * client cannot subscribe its way into another table's conversation, and a player who
 * leaves stops receiving it with their next message.
 *
 * <p>Delivery runs over the same STOMP connection as the game, but nothing in the game
 * depends on it: a chat failure is reported to the sender and goes no further.
 */
@Service
public class TableChatService {

    private static final Logger logger = LoggerFactory.getLogger(TableChatService.class);

    public static final int MAX_LENGTH = 300;
    public static final int HISTORY_SIZE = 50;

    /** At most this many messages in {@link #RATE_WINDOW} from one player at one table. */
    static final int RATE_LIMIT = 5;
    static final Duration RATE_WINDOW = Duration.ofSeconds(10);

    private final TableChatMessageRepository repository;
    private final PokerGameService pokerGameService;
    private final GameNotificationService notificationService;

    /** Recent send times per player per table, for the rate limit. */
    private final Map<String, Deque<Instant>> recentSends = new ConcurrentHashMap<>();

    public TableChatService(TableChatMessageRepository repository,
                            PokerGameService pokerGameService,
                            GameNotificationService notificationService) {
        this.repository = repository;
        this.pokerGameService = pokerGameService;
        this.notificationService = notificationService;
    }

    /**
     * Stores a message from a seated player and delivers it to everyone seated at the
     * table, the sender included.
     *
     * <p>A send carrying a client id that was already stored -- a retry after the
     * connection dropped before the answer arrived -- returns the stored message instead of
     * keeping a second copy.
     */
    @Transactional
    public ChatMessageDto post(UUID tableId, UUID userId, String rawContent, String clientId) {
        Player seat = requireSeat(tableId, userId);
        String content = clean(rawContent);
        String id = cleanClientId(clientId);

        if (id != null) {
            var existing = repository.findByTableIdAndSenderUserIdAndClientId(tableId, userId, id);
            if (existing.isPresent()) {
                return ChatMessageDto.from(existing.get());
            }
        }

        checkRate(tableId, userId);

        // Two copies of one retry racing each other both pass the lookup above; the unique
        // constraint on the client id turns the second into a failed send, not a duplicate.
        TableChatMessage saved = repository.save(
                new TableChatMessage(tableId, userId, seat.getId(), seat.getName(), content, id));

        ChatMessageDto message = ChatMessageDto.from(saved);
        deliver(tableId, message);
        return message;
    }

    /**
     * The chat as a seated player sees it on opening: the latest messages, oldest first,
     * or the ones before {@code before} when scrolling back.
     */
    @Transactional(readOnly = true)
    public List<ChatMessageDto> history(UUID tableId, UUID userId, Instant before, int limit) {
        requireSeat(tableId, userId);
        int size = Math.max(1, Math.min(limit, HISTORY_SIZE));
        PageRequest page = PageRequest.of(0, size);

        List<TableChatMessage> newestFirst = before == null
                ? repository.findByTableIdOrderByCreatedAtDesc(tableId, page)
                : repository.findByTableIdAndCreatedAtBeforeOrderByCreatedAtDesc(tableId, before, page);

        return newestFirst.reversed().stream().map(ChatMessageDto::from).toList();
    }

    /** The caller's seat at the table: only a seated player may read or write its chat. */
    private Player requireSeat(UUID tableId, UUID userId) {
        if (userId == null) {
            throw new AccessDeniedException("You must be signed in to chat");
        }
        return pokerGameService.findSeatForUser(tableId, userId)
                .filter(seat -> !seat.isLeaving())
                .orElseThrow(() -> new AccessDeniedException("Only players seated at this table can use its chat"));
    }

    /** Sends the message to every account seated at the table, on its own user queue. */
    private void deliver(UUID tableId, ChatMessageDto message) {
        Game game = pokerGameService.getGame(tableId).orElse(null);
        if (game == null) {
            return;
        }
        String destination = "/queue/chat/" + tableId;
        for (Player seat : game.getPlayers()) {
            if (seat.getUserId() == null || seat.isLeaving()) {
                continue;
            }
            try {
                notificationService.sendToUser(seat.getName(), destination, message);
            } catch (Exception e) {
                // One seat's delivery failing must not cost the others theirs; that seat
                // catches up from history when it next opens or reconnects.
                logger.warn("Chat delivery to {} at table {} failed: {}", seat.getName(), tableId, e.getMessage());
            }
        }
    }

    /**
     * Plain text, on one line, within the limit. Control characters are removed and line
     * breaks become spaces. Markup is left as the characters it is: clients render a
     * message as text, never as HTML, so it is shown rather than run.
     */
    static String clean(String raw) {
        if (raw == null) {
            throw new IllegalArgumentException("A message cannot be empty");
        }
        String text = raw.replaceAll("[\\r\\n\\t]+", " ")
                .replaceAll("\\p{Cc}", "")
                .strip();
        if (text.isEmpty()) {
            throw new IllegalArgumentException("A message cannot be empty");
        }
        if (text.codePointCount(0, text.length()) > MAX_LENGTH) {
            throw new IllegalArgumentException("A message can be at most " + MAX_LENGTH + " characters");
        }
        return text;
    }

    private static String cleanClientId(String clientId) {
        if (clientId == null || clientId.isBlank()) {
            return null;
        }
        if (clientId.length() > 64 || !clientId.matches("[A-Za-z0-9_-]+")) {
            throw new IllegalArgumentException("Invalid message id");
        }
        return clientId;
    }

    private void checkRate(UUID tableId, UUID userId) {
        Instant now = Instant.now();
        Deque<Instant> sends = recentSends.computeIfAbsent(tableId + ":" + userId, key -> new ArrayDeque<>());
        synchronized (sends) {
            while (!sends.isEmpty() && sends.peekFirst().isBefore(now.minus(RATE_WINDOW))) {
                sends.pollFirst();
            }
            if (sends.size() >= RATE_LIMIT) {
                throw new ChatRateLimitedException("You're sending messages too quickly. Wait a moment.");
            }
            sends.addLast(now);
        }
    }
}
