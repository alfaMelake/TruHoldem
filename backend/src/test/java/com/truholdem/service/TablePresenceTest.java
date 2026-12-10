package com.truholdem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.truholdem.model.Game;
import com.truholdem.model.Player;
import com.truholdem.model.TableSession;
import com.truholdem.model.TableStatus;

/**
 * When a table is allowed to conclude that a seat has been abandoned.
 *
 * <p>The cost of the two possible mistakes is wildly lopsided. Holding a dead seat open
 * leaves a table dealing to nobody, which is annoying. Freeing a live one takes a player's
 * seat and their stack out from under them mid-session and can empty the table they were
 * playing at, which is unacceptable -- so a seat is only given up when every sign of life
 * has stopped.
 *
 * <p>The case that matters most is a player with the table open in a window that is not in
 * front. Browsers throttle background timers hard -- roughly one wake a minute, and less
 * once a tab has been hidden a while -- so an HTTP check-in on a timer is not evidence of
 * anything much. Their WebSocket session is, and it is what these tests pin down.
 *
 * <p>With one qualification, which is the other half of these tests: a session counts
 * only while it is still speaking. A browser that is closed or killed does not close its
 * socket, so "the subscription is registered" and "somebody is there" are different
 * questions, and answering the second with the first is what left tables dealing hand
 * after hand to a player who had put their phone away.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("Table presence")
class TablePresenceTest {

    @Mock
    private PokerGameService pokerGameService;

    private TablePresenceService presence;
    private TableClockService clock;

    private Game table;
    private Player alice;
    private Player bob;

    @BeforeEach
    void setUp() {
        presence = new TablePresenceService();

        // absentSeconds of 0 means "as impatient as this can possibly be": anything that
        // survives here survives because presence said so, not because time was short.
        clock = new TableClockService(pokerGameService, presence, 5, 0);

        table = new Game();
        table.setId(UUID.randomUUID());
        table.setTableStatus(TableStatus.WAITING);

        alice = new Player("alice", 1000);
        alice.setUserId(UUID.randomUUID());
        bob = new Player("bob", 1000);
        bob.setUserId(UUID.randomUUID());
        table.addPlayer(alice);
        table.addPlayer(bob);
    }

    @Nested
    @DisplayName("A seat with the table open")
    class WithTheTableOpen {

        @Test
        @DisplayName("is kept even when it never checks in over HTTP")
        void isKeptEvenWhenItNeverChecksInOverHttp() {
            presence.watch("session-alice", table.getId(), "alice");
            presence.watch("session-bob", table.getId(), "bob");

            when(pokerGameService.listLiveTables()).thenReturn(List.of(table));
            clock.tick();

            verify(pokerGameService, never()).leaveTable(any(), any(), any());
        }

        @Test
        @DisplayName("is kept while any one of its windows is still open")
        void isKeptWhileAnyOneOfItsWindowsIsStillOpen() {
            presence.watch("first-window", table.getId(), "alice");
            presence.watch("second-window", table.getId(), "alice");

            presence.stopWatching("first-window");

            assertThat(presence.isWatching(table.getId(), "alice")).isTrue();
        }

        @Test
        @DisplayName("counts at every table one socket has open at once")
        void countsAtEveryTableOneSocketHasOpen() {
            UUID secondTable = UUID.randomUUID();
            presence.watch("session-alice", table.getId(), "alice");
            presence.watch("session-alice", secondTable, "alice");

            assertThat(presence.isWatching(table.getId(), "alice")).isTrue();
            assertThat(presence.isWatching(secondTable, "alice")).isTrue();
        }

        @Test
        @DisplayName("closing one table's tab leaves the socket's other tables open")
        void closingOneTabLeavesTheOthers() {
            UUID secondTable = UUID.randomUUID();
            presence.watch("session-alice", table.getId(), "alice");
            presence.watch("session-alice", secondTable, "alice");

            presence.stopWatching("session-alice", table.getId());

            assertThat(presence.isWatching(table.getId(), "alice")).isFalse();
            assertThat(presence.isWatching(secondTable, "alice")).isTrue();

            // The socket closing takes the rest with it.
            presence.stopWatching("session-alice");
            assertThat(presence.isWatching(secondTable, "alice")).isFalse();
        }

        @Test
        @DisplayName("hearing from a socket keeps every table on it alive")
        void hearingKeepsEveryTableAlive() {
            UUID secondTable = UUID.randomUUID();
            presence.watch("session-alice", table.getId(), "alice");
            presence.watch("session-alice", secondTable, "alice");
            presence.silenceForTesting("session-alice", java.time.Duration.ofMinutes(5));
            assertThat(presence.isWatching(secondTable, "alice")).isFalse();

            presence.heard("session-alice");

            assertThat(presence.isWatching(table.getId(), "alice")).isTrue();
            assertThat(presence.isWatching(secondTable, "alice")).isTrue();
        }
    }

    @Nested
    @DisplayName("A seat whose page has gone")
    class WhosePageHasGone {

        @Test
        @DisplayName("is freed once it stops checking in as well")
        void isFreedOnceItStopsCheckingInAsWell() {
            presence.watch("session-alice", table.getId(), "alice");
            presence.watch("session-bob", table.getId(), "bob");

            // alice closes the tab; bob is still sitting there.
            presence.stopWatching("session-alice");

            when(pokerGameService.listLiveTables()).thenReturn(List.of(table));
            clock.tick();

            verify(pokerGameService).leaveTable(table.getId(), alice.getId(), TableSession.EndReason.ABSENT);
            verify(pokerGameService, never()).leaveTable(eq(table.getId()), eq(bob.getId()), any());
        }

        @Test
        @DisplayName("is left alone while it is still checking in")
        void isLeftAloneWhileItIsStillCheckingIn() {
            // No socket at all -- only the HTTP fallback -- but a grace period that has
            // not run out yet.
            TableClockService patientClock = new TableClockService(pokerGameService, presence, 5, 3600);

            when(pokerGameService.listLiveTables()).thenReturn(List.of(table));
            patientClock.tick();

            verify(pokerGameService, never()).leaveTable(any(), any(), any());
        }
    }

    @Nested
    @DisplayName("A seat whose socket has gone quiet")
    class WhoseSocketHasGoneQuiet {

        @Test
        @DisplayName("stops counting as present once nothing arrives on the session")
        void stopsCountingAsPresentOnceNothingArrivesOnTheSession() {
            // Closing a phone browser does not close its socket: the server goes on
            // holding a connection nobody is reading, for as long as TCP lets it. A
            // subscription that is merely registered therefore proves nothing, and
            // treating it as proof is what kept dealing hands to a player who had gone.
            presence.watch("session-alice", table.getId(), "alice");
            assertThat(presence.isWatching(table.getId(), "alice")).isTrue();

            presence.silenceForTesting("session-alice", Duration.ofMinutes(5));

            assertThat(presence.isWatching(table.getId(), "alice")).isFalse();
        }

        @Test
        @DisplayName("counts again the moment a frame arrives on it")
        void countsAgainTheMomentAFrameArrivesOnIt() {
            // Heartbeats are frames, so an idle but live page keeps its seat.
            presence.watch("session-alice", table.getId(), "alice");
            presence.silenceForTesting("session-alice", Duration.ofMinutes(5));

            presence.heard("session-alice");

            assertThat(presence.isWatching(table.getId(), "alice")).isTrue();
        }
    }

    @Nested
    @DisplayName("Moving between tables")
    class MovingBetweenTables {

        @Test
        @DisplayName("stops counting the socket as present at the table it left")
        void stopsCountingTheSocketAsPresentAtTheTableItLeft() {
            UUID other = UUID.randomUUID();

            // Opening another table is not leaving this one -- players keep several open --
            // so moving is opening the new one and closing (unsubscribing) the old.
            presence.watch("session-alice", table.getId(), "alice");
            presence.watch("session-alice", other, "alice");
            presence.stopWatching("session-alice", table.getId());

            assertThat(presence.isWatching(table.getId(), "alice")).isFalse();
            assertThat(presence.isWatching(other, "alice")).isTrue();
        }
    }
}
