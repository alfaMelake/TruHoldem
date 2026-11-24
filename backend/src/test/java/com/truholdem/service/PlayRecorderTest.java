package com.truholdem.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@DisplayName("The record of play")
class PlayRecorderTest {

    private final PlayRecorder recorder = new PlayRecorder();
    private final List<String> made = new CopyOnWriteArrayList<>();

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private void commit() {
        List.copyOf(TransactionSynchronizationManager.getSynchronizations()).forEach(TransactionSynchronization::afterCommit);
        recorder.finish();
    }

    @Test
    @DisplayName("waits for the move to be stored, and keeps its order")
    void afterCommit() {
        TransactionSynchronizationManager.initSynchronization();
        for (int i = 0; i < 50; i++) {
            String entry = "entry " + i;
            recorder.record(() -> made.add(entry));
        }
        assertThat(made).isEmpty();

        commit();
        assertThat(made).hasSize(50).first().isEqualTo("entry 0");
        assertThat(made).last().isEqualTo("entry 49");
    }

    @Test
    @DisplayName("has nothing of a move that was refused")
    void rolledBack() {
        TransactionSynchronizationManager.initSynchronization();
        recorder.record(() -> made.add("a move"));
        TransactionSynchronizationManager.getSynchronizations()
                .forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
        recorder.finish();
        assertThat(made).isEmpty();
    }

    @Test
    @DisplayName("does not fail a move made as the server stops")
    void stopping() {
        recorder.finish();
        TransactionSynchronizationManager.initSynchronization();
        recorder.record(() -> made.add("too late"));
        commit();
        assertThat(made).isEmpty();
    }

    @Test
    @DisplayName("goes on after an entry that could not be made")
    void failures() {
        TransactionSynchronizationManager.initSynchronization();
        recorder.record(() -> {
            throw new IllegalStateException("no database");
        });
        recorder.record(() -> made.add("the next"));
        commit();
        assertThat(made).containsExactly("the next");
    }
}
