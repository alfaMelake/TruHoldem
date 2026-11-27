package com.truholdem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.truholdem.model.Game;
import com.truholdem.model.Player;
import com.truholdem.model.TableStatus;
import com.truholdem.model.Tournament;

/**
 * What survives an interruption, and what reaches the players: updates only once they are
 * committed, a restart that does not time everybody out, and prize pools paid in full.
 */
@DisplayName("Recovery and delivery")
class RecoveryAndDeliveryTest {

    @Nested
    @DisplayName("updates to players")
    class Delivery {

        private SimpMessagingTemplate messaging;
        private GameNotificationService notifications;
        private Game game;

        @BeforeEach
        @SuppressWarnings("unchecked")
        void setUp() {
            messaging = mock(SimpMessagingTemplate.class);
            ObjectProvider<TableSequencer.SharedCounter> noCluster = mock(ObjectProvider.class);
            when(noCluster.getIfAvailable()).thenReturn(null);
            notifications = new GameNotificationService(messaging, new TableSequencer(noCluster));
            game = new Game();
            game.setId(UUID.randomUUID());
            Player seat = new Player("alice", 1000);
            seat.setUserId(UUID.randomUUID());
            game.getPlayers().add(seat);
            TransactionSynchronizationManager.initSynchronization();
        }

        @AfterEach
        void tearDown() {
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.clearSynchronization();
            }
        }

        @Test
        @DisplayName("are held until the change is committed, then sent")
        void heldUntilCommit() {
            notifications.broadcastGameUpdate(game);
            verify(messaging, never()).convertAndSend(anyString(), any(Object.class));
            verify(messaging, never()).convertAndSendToUser(anyString(), anyString(), any(Object.class));

            List<TransactionSynchronization> pending = TransactionSynchronizationManager.getSynchronizations();
            pending.forEach(TransactionSynchronization::afterCommit);

            verify(messaging, times(1)).convertAndSend(eq("/topic/game/" + game.getId()), any(Object.class));
            verify(messaging, times(1)).convertAndSendToUser(eq("alice"), anyString(), any(Object.class));
        }

        @Test
        @DisplayName("are never sent for a change that is rolled back")
        void droppedOnRollback() {
            notifications.broadcastGameUpdate(game);

            // A rolled-back transaction runs afterCompletion, never afterCommit.
            TransactionSynchronizationManager.getSynchronizations()
                    .forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

            verify(messaging, never()).convertAndSend(anyString(), any(Object.class));
            verify(messaging, never()).convertAndSendToUser(anyString(), anyString(), any(Object.class));
        }
    }

    @Nested
    @DisplayName("a restart")
    class Restart {

        @Test
        @DisplayName("gives a seat whose turn ran out while the server was down its full time again")
        void freshClock() {
            PokerGameService games = mock(PokerGameService.class);
            Game running = new Game();
            running.setId(UUID.randomUUID());
            running.setTableStatus(TableStatus.RUNNING);
            running.setTurnSeconds(40);
            running.setTurnEndsAt(Instant.now().minusSeconds(90));
            Game onTime = new Game();
            onTime.setId(UUID.randomUUID());
            onTime.setTableStatus(TableStatus.RUNNING);
            onTime.setTurnEndsAt(Instant.now().plusSeconds(20));
            when(games.listLiveTables()).thenReturn(List.of(running, onTime));

            new TableClockService(games, new TablePresenceService(), 5, 180).resumeAfterRestart();

            verify(games).startTurnClock(running.getId(), 40);
            verify(games, never()).startTurnClock(eq(onTime.getId()), org.mockito.ArgumentMatchers.anyInt());
        }

        @Test
        @DisplayName("gives a straddle decision its own five seconds")
        void straddleClock() {
            PokerGameService games = mock(PokerGameService.class);
            Game straddling = new Game();
            straddling.setId(UUID.randomUUID());
            straddling.setTableStatus(TableStatus.RUNNING);
            straddling.setStraddleOpen(true);
            straddling.setTurnEndsAt(Instant.now().minusSeconds(30));
            when(games.listLiveTables()).thenReturn(List.of(straddling));

            new TableClockService(games, new TablePresenceService(), 5, 180).resumeAfterRestart();

            verify(games).startTurnClock(straddling.getId(), Game.STRADDLE_SECONDS);
        }
    }

    @Nested
    @DisplayName("tournament prizes")
    class Prizes {

        @Test
        @DisplayName("pay out the whole prize pool: what rounding takes off goes to first place")
        void wholePool() {
            Tournament t = mock(Tournament.class, org.mockito.Mockito.CALLS_REAL_METHODS);
            org.mockito.Mockito.doReturn(250).when(t).getPrizePool();
            org.mockito.Mockito.doReturn(List.of(65, 35)).when(t).getPayoutStructure();

            // 65% of 250 is 162.5 and 35% is 87.5: rounded down, 162 + 87 = 249.
            assertThat(t.calculatePrizeForPosition(1)).isEqualTo(163);
            assertThat(t.calculatePrizeForPosition(2)).isEqualTo(87);
            assertThat(t.calculatePrizeForPosition(3)).isZero();
        }

        @Test
        @DisplayName("of 1,000 across 50/30/20 are exact")
        void exact() {
            Tournament t = mock(Tournament.class, org.mockito.Mockito.CALLS_REAL_METHODS);
            org.mockito.Mockito.doReturn(1000).when(t).getPrizePool();
            org.mockito.Mockito.doReturn(List.of(50, 30, 20)).when(t).getPayoutStructure();

            assertThat(List.of(t.calculatePrizeForPosition(1), t.calculatePrizeForPosition(2),
                    t.calculatePrizeForPosition(3))).containsExactly(500, 300, 200);
        }
    }
}
