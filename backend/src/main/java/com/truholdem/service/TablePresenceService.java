package com.truholdem.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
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
 *       signal that leads, because it is the one a browser cannot quietly throttle away
 *       -- see below. What it is emphatically <em>not</em> is proof that the page still
 *       exists: a browser that is closed, killed, or carried out of signal does not
 *       close its socket, and the server holds a connection nobody is reading until TCP
 *       gives up on it hours later. So the subscription is only counted while the
 *       session is still speaking -- STOMP heartbeats keep an idle one audible -- rather
 *       than for as long as it is merely registered.</li>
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

    /**
     * How long a WebSocket session may go without saying anything before it stops
     * counting as somebody sitting at the table.
     *
     * <p>Several times the heartbeat interval the socket is configured for, so a few
     * dropped or delayed beats are not read as a player who has left. Being generous
     * here costs little: a seat is only freed when the HTTP check-in has gone quiet as
     * well, and that has a far longer grace period of its own.
     */
    private static final Duration SOCKET_SILENCE_LIMIT = Duration.ofSeconds(45);

    /** Last HTTP check-in per seat, keyed by table and seat. */
    private final Map<UUID, Map<UUID, Instant>> lastSeenByTable = new ConcurrentHashMap<>();

    /**
     * The tables each live WebSocket session is watching, as whom, and when last heard.
     * One session can watch several: a player can have several tables open at once, all
     * on the one socket.
     */
    private final Map<String, Map<UUID, Watcher>> watchersBySession = new ConcurrentHashMap<>();

    /**
     * One open table page: a STOMP session, the table it is watching, whose it is, and
     * when a frame last arrived on it.
     */
    private record Watcher(UUID tableId, String username, Instant lastHeard) {

        Watcher heardNow() {
            return new Watcher(tableId, username, Instant.now());
        }

        boolean isAudible(Instant now) {
            return Duration.between(lastHeard, now).compareTo(SOCKET_SILENCE_LIMIT) < 0;
        }
    }

    // ------------------------------------------------------------------
    // WebSocket presence -- the signal that leads
    // ------------------------------------------------------------------

    /**
     * Records that a socket has opened a table and is watching it, alongside any other
     * tables it already has open.
     */
    public void watch(String sessionId, UUID tableId, String username) {
        if (sessionId == null || tableId == null || username == null) {
            return;
        }

        watchersBySession
                .computeIfAbsent(sessionId, id -> new ConcurrentHashMap<>())
                .put(tableId, new Watcher(tableId, username, Instant.now()));
        logger.debug("{} is watching table {} on session {}", username, tableId, sessionId);
    }

    /**
     * Records that a frame arrived on this session, so there is still something running
     * at the other end of it.
     *
     * <p>Called for every frame, heartbeats included. A session nobody has heard from is
     * one whose browser is, as far as anything here can tell, gone.
     */
    public void heard(String sessionId) {
        if (sessionId == null) {
            return;
        }
        Map<UUID, Watcher> watchers = watchersBySession.get(sessionId);
        if (watchers != null) {
            watchers.replaceAll((table, watcher) -> watcher.heardNow());
        }
    }

    /**
     * Backdates when a session was last heard from, so a test can have a socket fall
     * silent without waiting out the real grace period.
     */
    void silenceForTesting(String sessionId, Duration silence) {
        Map<UUID, Watcher> watchers = watchersBySession.get(sessionId);
        if (watchers != null) {
            watchers.replaceAll((table, watcher) ->
                    new Watcher(watcher.tableId(), watcher.username(), Instant.now().minus(silence)));
        }
    }

    /** Forgets a socket and every table it was watching: it has closed. */
    public void stopWatching(String sessionId) {
        Map<UUID, Watcher> watchers = watchersBySession.remove(sessionId);
        if (watchers != null) {
            logger.debug("Session {} stopped watching tables {}", sessionId, watchers.keySet());
        }
    }

    /**
     * Forgets one table a socket was watching -- the player closed that table's tab --
     * leaving any others it still has open.
     */
    public void stopWatching(String sessionId, UUID tableId) {
        if (sessionId == null || tableId == null) {
            return;
        }
        watchersBySession.computeIfPresent(sessionId, (id, watchers) -> {
            watchers.remove(tableId);
            return watchers.isEmpty() ? null : watchers;
        });
        logger.debug("Session {} stopped watching table {}", sessionId, tableId);
    }

    /**
     * Whether this account has a table open right now.
     *
     * <p>Answered by looking for a session that is both watching this table as them and
     * has been heard from recently. Somebody may have the same table open in two
     * windows, so one of them going quiet does not mean they have left.
     */
    public boolean isWatching(UUID tableId, String username) {
        Instant now = Instant.now();
        return watchersBySession.values().stream()
                .map(watchers -> watchers.get(tableId))
                .anyMatch(w -> w != null
                        && w.username().equals(username)
                        && w.isAudible(now));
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
        watchersBySession.values().forEach(watchers -> watchers.remove(tableId));
        watchersBySession.values().removeIf(Map::isEmpty);
    }
}
