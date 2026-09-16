package com.truholdem.service;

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
 * <p>An open table page says so every few seconds. What is recorded here is the last time
 * each seat did, and {@link TableClockService} clears out the seats that have gone quiet.
 *
 * <p>Held in memory rather than on the seat row. It changes several times a minute per
 * player and is worth nothing after a restart -- a restart means every client is about to
 * reconnect and announce itself anyway. The one thing that must not happen is a restart
 * reading as "everybody left", so an unknown seat counts as present until it has been
 * given a chance to check in; see {@link #lastSeen}.
 *
 * <p>With more than one server instance this would have to move to shared storage, for
 * the same reason the turn clock would: each instance would otherwise only ever hear from
 * the clients that happen to be connected to it, and would evict everybody else.
 */
@Service
public class TablePresenceService {

    /** Last time each seat's browser said it was still there, keyed by table and seat. */
    private final Map<UUID, Map<UUID, Instant>> lastSeenByTable = new ConcurrentHashMap<>();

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
     * How long since this seat last checked in.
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
    }
}
