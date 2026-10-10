package com.truholdem.service;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * One lock per tournament, held around every change to it.
 *
 * <p>A tournament is changed from two directions at once: players and its creator through
 * the API (register, rebuy, pause...), and the tournament director's clock, which settles
 * hands and moves players every second. Both touch the same rows, so without this they
 * would trip over each other's optimistic locks and one side's work would be thrown away.
 * The lock is taken outside the transaction, so a change is committed before the next
 * one reads.
 *
 * <p>In-memory, like the table clock: with more than one server instance this would have
 * to become a distributed lock.
 */
@Component
public class TournamentLocks {

    private final Map<UUID, ReentrantLock> locks = new ConcurrentHashMap<>();

    public <T> T withLock(UUID tournamentId, Supplier<T> work) {
        ReentrantLock lock = locks.computeIfAbsent(tournamentId, id -> new ReentrantLock());
        lock.lock();
        try {
            return work.get();
        } finally {
            lock.unlock();
        }
    }

    public void run(UUID tournamentId, Runnable work) {
        withLock(tournamentId, () -> {
            work.run();
            return null;
        });
    }
}
