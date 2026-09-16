package com.truholdem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
 * anything much. Their WebSocket subscription is, and it is what these tests pin down.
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
        clock = new TableClockService(pokerGameService, presence, 30, 5, 0);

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

            when(pokerGameService.listTables()).thenReturn(List.of(table));
            clock.tick();

            verify(pokerGameService, never()).leaveTable(any(), any());
        }

        @Test
        @DisplayName("is kept while any one of its windows is still open")
        void isKeptWhileAnyOneOfItsWindowsIsStillOpen() {
            presence.watch("first-window", table.getId(), "alice");
            presence.watch("second-window", table.getId(), "alice");

            presence.stopWatching("first-window");

            assertThat(presence.isWatching(table.getId(), "alice")).isTrue();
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

            when(pokerGameService.listTables()).thenReturn(List.of(table));
            clock.tick();

            verify(pokerGameService).leaveTable(table.getId(), alice.getId());
            verify(pokerGameService, never()).leaveTable(table.getId(), bob.getId());
        }

        @Test
        @DisplayName("is left alone while it is still checking in")
        void isLeftAloneWhileItIsStillCheckingIn() {
            // No socket at all -- only the HTTP fallback -- but a grace period that has
            // not run out yet.
            TableClockService patientClock = new TableClockService(pokerGameService, presence, 30, 5, 3600);

            when(pokerGameService.listTables()).thenReturn(List.of(table));
            patientClock.tick();

            verify(pokerGameService, never()).leaveTable(any(), any());
        }
    }

    @Nested
    @DisplayName("Moving between tables")
    class MovingBetweenTables {

        @Test
        @DisplayName("stops counting the socket as present at the table it left")
        void stopsCountingTheSocketAsPresentAtTheTableItLeft() {
            UUID other = UUID.randomUUID();

            presence.watch("session-alice", table.getId(), "alice");
            presence.watch("session-alice", other, "alice");

            assertThat(presence.isWatching(table.getId(), "alice")).isFalse();
            assertThat(presence.isWatching(other, "alice")).isTrue();
        }
    }
}
