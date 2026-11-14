package com.truholdem.service;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Numbers each table's broadcasts, one up each time, so a client can tell when it has
 * missed one.
 *
 * <p>Every broadcast carries the whole table, so a missed one loses no state. What it
 * loses is continuity: a client animating from the update before the gap would animate
 * something that never happened. Seeing the numbers jump, it puts the table straight.
 *
 * <p>Numbers come with an epoch, the run they belong to. When counting starts again from
 * one -- this server restarted, or the cluster's counter expired -- the epoch changes, so
 * a low number reads as a fresh start rather than a replay to be dropped.
 *
 * <p>In a cluster the count is kept in Redis, behind {@link SharedCounter} (the WebSocket
 * cluster's event store implements it), so every node numbers a table's broadcasts from
 * the same counter. On a single node, or whenever Redis
 * cannot be reached, it is kept here.
 */
@Component
public class TableSequencer {

    /** A broadcast's place in its table's sequence. */
    public record Stamp(long sequence, String epoch) {}

    /** A counter every node shares. */
    public interface SharedCounter {

        /** The next stamp for the table, or null if the shared counter cannot be reached. */
        Stamp nextSequence(UUID gameId);
    }

    /** This process's run: a restart begins a new one. */
    private final String localEpoch = UUID.randomUUID().toString();
    private final Map<UUID, AtomicLong> counters = new ConcurrentHashMap<>();
    private final ObjectProvider<SharedCounter> shared;

    public TableSequencer(ObjectProvider<SharedCounter> shared) {
        this.shared = shared;
    }

    /** The next number for this table's broadcasts. */
    public Stamp next(UUID gameId) {
        SharedCounter counter = shared.getIfAvailable();
        if (counter != null) {
            Stamp stamp = counter.nextSequence(gameId);
            if (stamp != null) {
                return stamp;
            }
        }
        long sequence = counters.computeIfAbsent(gameId, id -> new AtomicLong()).incrementAndGet();
        return new Stamp(sequence, localEpoch);
    }

    /** The table is gone; so is its count. */
    public void forget(UUID gameId) {
        counters.remove(gameId);
    }
}
