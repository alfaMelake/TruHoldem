package com.truholdem.service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import com.truholdem.dto.TableReactionDto;
import com.truholdem.exception.ReactionRateLimitedException;
import com.truholdem.model.Game;
import com.truholdem.model.Player;

/**
 * Emotes and throwables: a seated player shows how they feel on their own seat, or throws
 * something at another seat, and every screen on the table plays it.
 *
 * <p>Nothing is stored and nothing touches the hand. Who may send is decided from the seat
 * list, as for chat; who sees it is anybody watching, spectators included, the same as
 * anything else drawn on the felt.
 */
@Service
public class TableReactionService {

    public static final String EMOTE = "EMOTE";
    public static final String THROW = "THROW";

    static final Set<String> EMOTES = Set.of(
            "laugh", "cool", "think", "angry", "cry", "shock",
            "sweat", "sleep", "money", "party", "clap", "fire");

    static final Set<String> THROWABLES = Set.of(
            "poop", "tomato", "egg", "fish", "bomb", "beer", "rose", "kiss");

    /** At most this many in {@link #RATE_WINDOW} from one player at one table. */
    static final int RATE_LIMIT = 4;
    static final Duration RATE_WINDOW = Duration.ofSeconds(8);

    private final PokerGameService pokerGameService;
    private final GameNotificationService notificationService;

    private final Map<String, Deque<Instant>> recentSends = new ConcurrentHashMap<>();

    public TableReactionService(PokerGameService pokerGameService, GameNotificationService notificationService) {
        this.pokerGameService = pokerGameService;
        this.notificationService = notificationService;
    }

    /**
     * Plays an emote on the sender's seat, or a throwable from it to {@code targetPlayerId}'s.
     *
     * @return the reaction as it was sent to the table
     */
    public TableReactionDto send(UUID tableId, UUID userId, String kind, String item, UUID targetPlayerId,
                                 String clientId) {
        Player seat = requireSeat(tableId, userId);
        String type = kind == null ? "" : kind.trim().toUpperCase();
        String what = item == null ? "" : item.trim().toLowerCase();
        UUID target = null;

        switch (type) {
            case EMOTE -> {
                if (!EMOTES.contains(what)) {
                    throw new IllegalArgumentException("Unknown emote");
                }
            }
            case THROW -> {
                if (!THROWABLES.contains(what)) {
                    throw new IllegalArgumentException("Unknown throwable");
                }
                target = requireTarget(tableId, seat, targetPlayerId);
            }
            default -> throw new IllegalArgumentException("A reaction is an EMOTE or a THROW");
        }

        checkRate(tableId, userId);

        TableReactionDto reaction = new TableReactionDto(
                UUID.randomUUID(), tableId, type, what, seat.getId(), seat.getName(), target,
                cleanClientId(clientId), Instant.now());
        notificationService.broadcastReaction(tableId, reaction);
        return reaction;
    }

    private Player requireSeat(UUID tableId, UUID userId) {
        if (userId == null) {
            throw new AccessDeniedException("You must be signed in");
        }
        return pokerGameService.findSeatForUser(tableId, userId)
                .filter(seat -> !seat.isLeaving())
                .orElseThrow(() -> new AccessDeniedException("Only players seated at this table can do that"));
    }

    /** Another seat at the same table, still there. */
    private UUID requireTarget(UUID tableId, Player from, UUID targetPlayerId) {
        if (targetPlayerId == null) {
            throw new IllegalArgumentException("Pick a player to throw at");
        }
        if (targetPlayerId.equals(from.getId())) {
            throw new IllegalArgumentException("You can't throw at yourself");
        }
        Game game = pokerGameService.getGame(tableId)
                .orElseThrow(() -> new IllegalArgumentException("That table is gone"));
        return game.getPlayers().stream()
                .filter(p -> targetPlayerId.equals(p.getId()) && !p.isLeaving())
                .map(Player::getId)
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("That player is not at the table"));
    }

    private static String cleanClientId(String clientId) {
        if (clientId == null || clientId.isBlank()) {
            return null;
        }
        if (clientId.length() > 64 || !clientId.matches("[A-Za-z0-9_-]+")) {
            throw new IllegalArgumentException("Invalid reaction id");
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
                throw new ReactionRateLimitedException("Easy there. Wait a moment before the next one.");
            }
            sends.addLast(now);
        }
    }
}
