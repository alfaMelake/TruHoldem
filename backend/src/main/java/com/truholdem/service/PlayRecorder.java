package com.truholdem.service;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.DependsOn;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

/**
 * Keeps the record of play -- the hands and everybody's statistics -- apart from the play.
 *
 * <p>Each entry is made once the table's own change is safely stored, in the order they
 * came and one at a time. Made within that change, as they used to be, an entry for a move
 * that was then refused stayed in the record; two tables with the same players overwrote
 * one another's counts, or could block each other until one's move failed; and anything
 * wrong with a statistic was something wrong with the game.
 *
 * <p>It depends on the database's connection only so as to be done before that is closed,
 * when the server stops.
 */
@Component
@DependsOn("entityManagerFactory")
public class PlayRecorder {

    private static final Logger logger = LoggerFactory.getLogger(PlayRecorder.class);

    private final ExecutorService entries = Executors.newSingleThreadExecutor(work -> {
        Thread thread = new Thread(work, "play-recorder");
        thread.setDaemon(true);
        return thread;
    });

    /** Makes an entry when the transaction under way is done, or at once if there is none. */
    public void record(Runnable entry) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            entry.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    entries.execute(() -> make(entry));
                } catch (RejectedExecutionException e) {
                    // The move stands; the server is stopping.
                    logger.warn("An entry in the record of play came too late to make");
                }
            }
        });
    }

    private static void make(Runnable entry) {
        try {
            entry.run();
        } catch (RuntimeException e) {
            logger.warn("An entry in the record of play was lost: {}", e.toString());
        }
    }

    /** Lets what has been played already be recorded before the server stops. */
    @PreDestroy
    void finish() {
        entries.shutdown();
        try {
            if (!entries.awaitTermination(10, TimeUnit.SECONDS)) {
                logger.warn("Stopping with some of the record of play not made");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
