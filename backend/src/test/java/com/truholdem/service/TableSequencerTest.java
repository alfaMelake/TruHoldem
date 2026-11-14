package com.truholdem.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TableSequencerTest {

    @SuppressWarnings("unchecked")
    private static TableSequencer sequencer(TableSequencer.SharedCounter store) {
        ObjectProvider<TableSequencer.SharedCounter> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(store);
        return new TableSequencer(provider);
    }

    @Test
    @DisplayName("numbers a table's broadcasts one up each time, under one epoch")
    void numbersEachTableInTurn() {
        TableSequencer sequencer = sequencer(null);
        UUID table = UUID.randomUUID();

        TableSequencer.Stamp first = sequencer.next(table);
        TableSequencer.Stamp second = sequencer.next(table);

        assertThat(first.sequence()).isEqualTo(1);
        assertThat(second.sequence()).isEqualTo(2);
        assertThat(second.epoch()).isEqualTo(first.epoch()).isNotBlank();
    }

    @Test
    @DisplayName("keeps each table's count apart")
    void countsTablesApart() {
        TableSequencer sequencer = sequencer(null);
        UUID one = UUID.randomUUID();
        UUID two = UUID.randomUUID();

        sequencer.next(one);
        sequencer.next(one);

        assertThat(sequencer.next(two).sequence()).isEqualTo(1);
        assertThat(sequencer.next(one).sequence()).isEqualTo(3);
    }

    @Test
    @DisplayName("starts a forgotten table from one again")
    void forgetsClosedTables() {
        TableSequencer sequencer = sequencer(null);
        UUID table = UUID.randomUUID();
        sequencer.next(table);
        sequencer.next(table);

        sequencer.forget(table);

        assertThat(sequencer.next(table).sequence()).isEqualTo(1);
    }

    @Test
    @DisplayName("a new process counts under a new epoch, so a client takes its low numbers as a fresh start")
    void newProcessNewEpoch() {
        UUID table = UUID.randomUUID();
        assertThat(sequencer(null).next(table).epoch()).isNotEqualTo(sequencer(null).next(table).epoch());
    }

    @Test
    @DisplayName("uses the cluster's shared counter when there is one")
    void usesClusterCounter() {
        TableSequencer.SharedCounter store = mock(TableSequencer.SharedCounter.class);
        when(store.nextSequence(any())).thenReturn(new TableSequencer.Stamp(41, "cluster"));

        TableSequencer.Stamp stamp = sequencer(store).next(UUID.randomUUID());

        assertThat(stamp.sequence()).isEqualTo(41);
        assertThat(stamp.epoch()).isEqualTo("cluster");
    }

    @Test
    @DisplayName("counts locally while the cluster's counter cannot be reached")
    void fallsBackWhenRedisIsDown() {
        TableSequencer.SharedCounter store = mock(TableSequencer.SharedCounter.class);
        when(store.nextSequence(any())).thenReturn(null);

        assertThat(sequencer(store).next(UUID.randomUUID()).sequence()).isEqualTo(1);
    }
}
