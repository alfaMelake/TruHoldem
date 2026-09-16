package com.truholdem.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Who is actually sitting at each table right now.
 *
 * <p>A seat in the database only says somebody once sat down. It says nothing about
 * whether they are still there, and a player who closes the tab, loses their connection
 * or simply walks away never tells the server anything. Left alone, those seats stay
 * occupied forever: the table keeps counting them towards "enough players to deal", keeps
 * dealing them cards, and keeps timing them out turn after turn -- so one real player
 * ends up playing hand after hand against nobody.
 *
 * <p>Presence is answered from two independent signals, and a seat only counts as gone
 * when <em>both</em> are silent. Getting this wrong in the direction of over-eagerness is
 * far worse than being slow: evicting somebody who is sitting right there costs them
 * their seat and their stack, and empties the table they were playing at.
 *
 * <ul>
 *   <li><b>An open table page holds a WebSocket subscription to its table.</b> This is the
 *       signal that matters, because it is the truth: the socket exists exactly as long as
 *       the page does, and the server is told the moment it closes. It is also the only
 *       signal a browser cannot quietly take away -- see below.</li>
 *   <li><b>An HTTP check-in</b>, as a fallback for a client whose socket is down but which
 *       is plainly still there.</li>
 * </ul>
 *
 * <p>The check-in cannot be trusted on its own. Browsers throttle timers in tabs that are
 * not in front: Chrome clamps a background tab to roughly one timer wake a minute, and
 * after a few minutes hidden it drops to about one every five. A player with the table
 * open in a second window is a completely ordinary thing to be -- it is how anyone tests a
 * two-player game -- and a presence rule built on a {@code setInterval} evicts them for it.
 * WebSocket delivery is not throttled that way, which is why the socket leads here.
 *
 * <p>Held in memory rather than on the seat row. It changes several times a minute per
 * player and is worth nothing after a restart -- a restart means every client is about to
 * reconnect and announce itself anyway. The one thing that must not happen is a restart
 * reading as "everybody left", so an unknown seat counts as present until it has been
 * given a chance to check in; see {@link #silenceFor}.
 *
 * <p>With more than one server instance this would have to move to shared storage, for the
 * same reason the turn clock would: each instance would otherwise only ever hear from the
 * clients that happen to be connected to it, and would evict everybody else.
 */
@Service
public class TablePresenceService {

    private static final Logger logger = LoggerFactory.getLogger(TablePresenceService.class);

    /** Last HTTP check-in per seat, keyed by table and seat. */
    private final Map<UUID, Map<UUID, Instant>> lastSeenByTable = new ConcurrentHashMap<>();

    /** Which table each live WebSocket session is watching, and as whom. */
    private final Map<String, Watcher> watchersBySession = new ConcurrentHashMap<>();

    /** Account names currently watching each table over a WebSocket. */
    private final Map<UUID, Set<String>> watchersByTable = new ConcurrentHashMap<>();

    /** One open table page: a STOMP session, the table it is watching, and whose it is. */
    private record Watcher(UUID tableId, String username) {}

    // ------------------------------------------------------------------
    // WebSocket presence -- the signal that leads
    // ------------------------------------------------------------------

    /** Records that a socket has opened a table and is watching it. */
    public void watch(String sessionId, UUID tableId, String username) {
        if (sessionId == null || tableId == null || username == null) {
            return;
        }

        // One socket watches one table; moving to another table replaces the old entry
        // rather than leaving this session counted as present at a table it has left.
        stopWatching(sessionId);

        watchersBySession.put(sessionId, new Watcher(tableId, username));
        watchersByTable.computeIfAbsent(tableId, id -> ConcurrentHashMap.newKeySet()).add(username);
        logger.debug("{} is watching table {} on session {}", username, tableId, sessionId);
    }

    /** Forgets a socket, whether it closed or merely unsubscribed. */
    public void stopWatching(String sessionId) {
        Watcher watcher = watchersBySession.remove(sessionId);
        if (watcher == null) {
            return;
        }

        // Somebody may have the same table open in two windows, so this name is only
        // really gone once no session is holding it.
        boolean stillWatching = watchersBySession.values().stream()
                .anyMatch(other -> other.tableId().equals(watcher.tableId())
                        && other.username().equals(watcher.username()));

        if (!stillWatching) {
            Set<String> names = watchersByTable.get(watcher.tableId());
            if (names != null) {
                names.remove(watcher.username());
                if (names.isEmpty()) {
                    watchersByTable.remove(watcher.tableId());
                }
            }
        }
        logger.debug("Session {} stopped watching table {}", sessionId, watcher.tableId());
    }

    /** Whether this account has a table open right now. */
    public boolean isWatching(UUID tableId, String username) {
        Set<String> names = watchersByTable.get(tableId);
        return names != null && names.contains(username);
    }

    // ------------------------------------------------------------------
    // HTTP check-ins -- the fallback
    // ------------------------------------------------------------------

    /** Records that this seat is still being watched. */
    public void touch(UUID tableId, UUID playerId) {
        if (tableId == null || playerId == null) {
            return;
        }
        lastSeenByTable
                .computeIfAbsent(tableId, id -> new ConcurrentHashMap<>())
                .put(playerId, Instant.now());
    }

    /**
     * How long since this seat last checked in over HTTP.
     *
     * <p>A seat nobody has heard from yet -- freshly seated, or seated before a restart --
     * is treated as present and given the full grace period from now, so that a restart
     * cannot empty every table at once.
     */
    public Duration silenceFor(UUID tableId, UUID playerId) {
        Map<UUID, Instant> seats = lastSeenByTable.computeIfAbsent(tableId, id -> new ConcurrentHashMap<>());
        Instant lastSeen = seats.computeIfAbsent(playerId, id -> Instant.now());
        return Duration.between(lastSeen, Instant.now());
    }

    /** Drops a seat that has left, so nothing is remembered about it. */
    public void forget(UUID tableId, UUID playerId) {
        Map<UUID, Instant> seats = lastSeenByTable.get(tableId);
        if (seats != null) {
            seats.remove(playerId);
            if (seats.isEmpty()) {
                lastSeenByTable.remove(tableId);
            }
        }
    }

    /** Drops everything remembered about a table. */
    public void forgetTable(UUID tableId) {
        lastSeenByTable.remove(tableId);
        watchersByTable.remove(tableId);
        watchersBySession.values().removeIf(w -> w.tableId().equals(tableId));
    }
}
